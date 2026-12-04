package com.magiii.televipnext.settings.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient;

/**
 * Full-screen first-run onboarding gate inside TeleVip Next Settings.
 * Automatically bypassed forever once the current Telegram account is confirmed as a member
 * of {@code @televipnext}; otherwise requires tapping Join (1-tap MTProto join) before granting
 * access, failing open if join cannot complete so users are never locked out.
 */
public final class WelcomeGate {

    public static final String OFFICIAL_CHANNEL_USERNAME = "televipnext";
    public static final String PREF_JOIN_DISMISSED = "JTV";

    public interface Callbacks {
        void onUnlocked(boolean justJoined);
        void onCloseRequested();
    }

    private final Context context;
    private final boolean rtl;
    private final Callbacks callbacks;

    private final LinearLayout root;
    private final LinearLayout bottomDock;
    private final TextView joinBtn;

    private TelegramChannelClient.ChannelInfo knownPeer;
    private TelegramChannelClient.Handle activeHandle;
    private boolean checking = false;
    private boolean joining = false;
    private boolean unlocked = false;
    private boolean destroyed = false;

    public static boolean shouldShowGate() {
        if (ConfigPreferences.getBoolean(PREF_JOIN_DISMISSED)) {
            return false;
        }
        TelegramChannelClient.ChannelInfo local = TelegramChannelClient.getLocalChannel(OFFICIAL_CHANNEL_USERNAME);
        if (local != null && local.member) {
            ConfigPreferences.putBoolean(PREF_JOIN_DISMISSED, true);
            return false;
        }
        return true;
    }

    public WelcomeGate(
            Context context,
            UiDesign.Palette p,
            int statusBarHeight,
            int navBarHeight,
            Callbacks callbacks) {
        this.context = context;
        this.rtl = Translator.isRtl();
        this.callbacks = callbacks;

        Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        Typeface boldTf = Typeface.create("sans-serif-medium", Typeface.BOLD);

        this.root = new LinearLayout(context);
        this.root.setOrientation(LinearLayout.VERTICAL);
        this.root.setBackground(UiDesign.createAuroraBackground(p));
        this.root.setClickable(true);
        this.root.setFocusable(true);

        // 1. Top bar: Back / Exit button so closing always exits TeleVip Settings
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        topBar.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(14), statusBarHeight + dp(10), dp(14), dp(6));

        ImageView exitBtn = UiDesign.createBackCircleButton(context, p, () -> {
            if (callbacks != null) callbacks.onCloseRequested();
        });
        if (rtl) {
            exitBtn.setScaleX(-1f);
        }
        topBar.addView(exitBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));
        this.root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Centered scrollable onboarding hero + official channel card
        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);

        LinearLayout heroWrap = new LinearLayout(context);
        heroWrap.setOrientation(LinearLayout.VERTICAL);
        heroWrap.setGravity(Gravity.CENTER);
        heroWrap.setPadding(dp(20), dp(12), dp(20), dp(20));

        ImageView emblem = new ImageView(context);
        emblem.setImageDrawable(UiDesign.UiIcons.brandEmblemDrawable(p, dp(20)));
        emblem.setElevation(dp(6));
        LinearLayout.LayoutParams emblemLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        emblemLp.gravity = Gravity.CENTER_HORIZONTAL;
        emblemLp.bottomMargin = dp(18);
        heroWrap.addView(emblem, emblemLp);

        TextView titleTv = new TextView(context);
        titleTv.setText("TeleVip Next");
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
        titleTv.setTypeface(boldTf);
        titleTv.setLetterSpacing(-0.02f);
        titleTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = dp(8);
        heroWrap.addView(titleTv, titleLp);

        TextView subtitleTv = new TextView(context);
        subtitleTv.setText(Translator.get(Keys.WelcomeSubtitle));
        subtitleTv.setTextColor(p.textSecondary);
        subtitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        subtitleTv.setLineSpacing(dp(3f), 1.0f);
        subtitleTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.leftMargin = dp(10);
        subLp.rightMargin = dp(10);
        subLp.bottomMargin = dp(24);
        heroWrap.addView(subtitleTv, subLp);

        // Official channel card
        LinearLayout channelCard = new LinearLayout(context);
        channelCard.setOrientation(LinearLayout.VERTICAL);
        channelCard.setBackground(UiDesign.createCardDrawable(p, dp(p.cardRadiusDp)));
        channelCard.setClipToOutline(true);

        LinearLayout chRow = new LinearLayout(context);
        chRow.setOrientation(LinearLayout.HORIZONTAL);
        chRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        chRow.setGravity(Gravity.CENTER_VERTICAL);
        chRow.setPadding(dp(16), dp(14), dp(16), dp(14));

        ImageView tgBadge = new ImageView(context);
        tgBadge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                p, p.accentBlue, dp(12), UiDesign.ICON_TELEGRAM, Color.WHITE));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(42), dp(42));

        LinearLayout chTextCol = new LinearLayout(context);
        chTextCol.setOrientation(LinearLayout.VERTICAL);
        chTextCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView chNameTv = new TextView(context);
        chNameTv.setText("TeleVip Next");
        chNameTv.setTextColor(p.textPrimary);
        chNameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        chNameTv.setTypeface(mediumTf);
        chNameTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        chNameTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        chTextCol.addView(chNameTv);

        TextView chHandleTv = new TextView(context);
        chHandleTv.setText("@" + OFFICIAL_CHANNEL_USERNAME);
        chHandleTv.setTextColor(p.accentBlue);
        chHandleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        chHandleTv.setTypeface(mediumTf);
        chHandleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        chHandleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        handleLp.topMargin = dp(2);
        chTextCol.addView(chHandleTv, handleLp);

        LinearLayout.LayoutParams chTextLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rtl) {
            badgeLp.leftMargin = dp(14);
            chRow.addView(chTextCol, chTextLp);
            chRow.addView(tgBadge, badgeLp);
        } else {
            badgeLp.rightMargin = dp(14);
            chRow.addView(tgBadge, badgeLp);
            chRow.addView(chTextCol, chTextLp);
        }
        channelCard.addView(chRow);

        View div = new View(context);
        div.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f)));
        divLp.leftMargin = dp(16);
        divLp.rightMargin = dp(16);
        channelCard.addView(div, divLp);

        TextView cardDescTv = new TextView(context);
        cardDescTv.setText(Translator.get(Keys.JoinTeleVip));
        cardDescTv.setTextColor(p.textSecondary);
        cardDescTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        cardDescTv.setLineSpacing(dp(2.5f), 1.0f);
        cardDescTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        cardDescTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        cardDescTv.setPadding(dp(16), dp(13), dp(16), dp(14));
        channelCard.addView(cardDescTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        heroWrap.addView(channelCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(heroWrap, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        this.root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 3. Bottom action dock: Primary Join button + Close
        this.bottomDock = new LinearLayout(context);
        this.bottomDock.setOrientation(LinearLayout.VERTICAL);
        this.bottomDock.setPadding(dp(20), dp(10), dp(20), navBarHeight + dp(18));

        float primaryRadius = dp(p.usesFloatingChrome ? 16f : 12f);
        this.joinBtn = new TextView(context);
        this.joinBtn.setText(Translator.get(Keys.WelcomeJoinChannel));
        this.joinBtn.setTextColor(Color.WHITE);
        this.joinBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        this.joinBtn.setTypeface(mediumTf);
        this.joinBtn.setGravity(Gravity.CENTER);
        this.joinBtn.setSingleLine(true);
        this.joinBtn.setEllipsize(TextUtils.TruncateAt.END);
        this.joinBtn.setPadding(dp(16), 0, dp(16), 0);
        this.joinBtn.setBackground(UiDesign.createPrimaryButtonDrawable(p, primaryRadius));
        this.joinBtn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), primaryRadius));
        UiDesign.attachPressScale(this.joinBtn);
        this.joinBtn.setOnClickListener(v -> onJoinClicked());
        this.bottomDock.addView(this.joinBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        TextView closeBtn = new TextView(context);
        closeBtn.setText(Translator.get(Keys.WelcomeClose));
        closeBtn.setTextColor(p.textSecondary);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        closeBtn.setTypeface(mediumTf);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setSingleLine(true);
        closeBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(12)));
        UiDesign.attachPressScale(closeBtn);
        closeBtn.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onCloseRequested();
        });
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        closeLp.topMargin = dp(6);
        this.bottomDock.addView(closeBtn, closeLp);

        this.root.addView(this.bottomDock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        startInitialMembershipCheck();
    }

    public View getView() {
        return root;
    }

    public boolean isActive() {
        return !unlocked && !destroyed && root.getParent() != null;
    }

    public void updateNavBarInset(int navBottom) {
        if (bottomDock != null) {
            bottomDock.setPadding(dp(20), dp(10), dp(20), navBottom + dp(18));
        }
    }

    public void destroy() {
        destroyed = true;
        root.animate().cancel();
        cancelActiveHandle();
    }

    private void startInitialMembershipCheck() {
        TelegramChannelClient.ChannelInfo local = TelegramChannelClient.getLocalChannel(OFFICIAL_CHANNEL_USERNAME);
        if (local != null) {
            knownPeer = local;
            if (local.member) {
                root.post(() -> unlock(false, true));
            } else {
                syncButtonState();
            }
            return;
        }
        startAsyncMembershipCheck();
    }

    private void startAsyncMembershipCheck() {
        if (unlocked || destroyed) return;
        cancelActiveHandle();
        checking = true;
        syncButtonState();
        activeHandle = TelegramChannelClient.resolveChannel(OFFICIAL_CHANNEL_USERNAME, true, info -> {
            activeHandle = null;
            if (unlocked || destroyed) return;
            checking = false;
            if (info != null) {
                knownPeer = info;
                if (info.member) {
                    unlock(false, true);
                    return;
                }
            }
            syncButtonState();
        });
    }

    private void onJoinClicked() {
        if (unlocked || destroyed || checking || joining) return;
        cancelActiveHandle();
        joining = true;
        syncButtonState();

        activeHandle = TelegramChannelClient.joinChannel(OFFICIAL_CHANNEL_USERNAME, knownPeer, outcome -> {
            activeHandle = null;
            if (unlocked || destroyed) return;
            joining = false;
            if (outcome == TelegramChannelClient.JoinOutcome.JOINED) {
                unlock(true, true);
            } else if (outcome == TelegramChannelClient.JoinOutcome.FAILED_PERMANENT) {
                unlock(false, true);
            } else {
                // Transient network/timeout error: let user in for this session without persisting JTV
                unlock(false, false);
            }
        });
    }

    private void syncButtonState() {
        if (checking) {
            joinBtn.setText(Translator.get(Keys.WelcomeChecking));
            joinBtn.setEnabled(false);
            joinBtn.setAlpha(0.72f);
        } else if (joining) {
            joinBtn.setText(Translator.get(Keys.WelcomeJoining));
            joinBtn.setEnabled(false);
            joinBtn.setAlpha(0.72f);
        } else {
            joinBtn.setText(Translator.get(Keys.WelcomeJoinChannel));
            joinBtn.setEnabled(true);
            joinBtn.setAlpha(1f);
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
}
