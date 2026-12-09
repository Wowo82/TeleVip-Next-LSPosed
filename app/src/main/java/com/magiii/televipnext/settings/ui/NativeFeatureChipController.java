package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigItem;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.NativeConfigController;
import com.magiii.televipnext.Configs.NativeFeatureTarget;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.settings.NativeFeatureNavigator;
import com.magiii.televipnext.utils.Utils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Manages native-feature hint chips, live state synchronization, quick-toggle /
 * long-press navigation, and 1-of-2 mutual exclusion (or simultaneous coexistence
 * when Experimental mode is enabled) inside SettingsActivity.
 */
final class NativeFeatureChipController {

    interface Host {
        void showToast(String text, long durationMs);

        void hideToastImmediate();

        void syncUiForKeys(Set<String> keys);
    }

    private final Context context;
    private final Host host;
    private final List<NativeChipHandle> nativeChips = new ArrayList<>();

    private UiDesign.Palette currentPalette;
    private boolean isRtl;
    private String cachedClientName;

    NativeFeatureChipController(Context context, Host host) {
        this.context = context;
        this.host = host;
    }

    void reset(UiDesign.Palette palette, boolean isRtl, String clientDisplayName) {
        nativeChips.clear();
        this.currentPalette = palette;
        this.isRtl = isRtl;
        this.cachedClientName = clientDisplayName;
    }

    void clear() {
        nativeChips.clear();
    }

    void attachNativeHintChip(
            LinearLayout textCol,
            View tapTarget,
            ConfigItem item,
            NativeFeatureTarget target,
            UiDesign.Palette p) {
        final boolean jumpable = target != null && target.isJumpable();
        final boolean hasBinding = target != null && target.nativeConfigBinding != null;

        LinearLayout chipBox = new LinearLayout(context);
        chipBox.setOrientation(LinearLayout.HORIZONTAL);
        chipBox.setGravity(Gravity.CENTER_VERTICAL);
        chipBox.setPadding(dp(8), dp(3.5f), dp(8), dp(3.5f));
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setCornerRadius(dp(9));
        chipBox.setBackground(chipBg);

        TextView chipTv = new TextView(context);
        chipTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        chipTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chipTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        chipTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        ImageView chipIcon = null;
        if (jumpable) {
            chipIcon = new ImageView(context);
            chipIcon.setImageDrawable(UiDesign.UiIcons.openInClientIcon(p.nativeChipText, isRtl));
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(12), dp(12));
            if (isRtl) {
                iconLp.leftMargin = dp(5);
                chipBox.addView(chipTv);
                chipBox.addView(chipIcon, iconLp);
            } else {
                iconLp.rightMargin = dp(5);
                chipBox.addView(chipIcon, iconLp);
                chipBox.addView(chipTv);
            }
        } else {
            chipBox.addView(chipTv);
        }

        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chipLp.topMargin = dp(6f);
        chipLp.gravity = isRtl ? Gravity.RIGHT : Gravity.LEFT;
        textCol.addView(chipBox, chipLp);

        NativeChipHandle handle = new NativeChipHandle(
                item, target, chipTv, chipIcon, chipBg, jumpable);
        nativeChips.add(handle);
        applyNativeChipAppearance(handle);

        if (tapTarget == null && !jumpable && !hasBinding) {
            return;
        }
        View clickTarget = tapTarget != null ? tapTarget : chipBox;
        if (tapTarget == null && (jumpable || hasBinding)) {
            chipBox.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(9)));
        }
        clickTarget.setOnClickListener(v -> onNativeItemTapped(handle, chipBox));
        clickTarget.setOnLongClickListener(v -> onNativeItemLongPressed(handle));
    }

    void refreshNativeChipStates() {
        for (NativeChipHandle handle : nativeChips) {
            applyNativeChipAppearance(handle);
        }
    }

    /**
     * Called when SettingsActivity resumes or regains focus (e.g. returning from a client's
     * native settings page): reconciles 1-of-2 mutual exclusion across all items if Experimental
     * coexistence mode is OFF, syncs affected UI rows, and refreshes all chip states.
     */
    void onHostResumed() {
        if (!ConfigManager.isAllowNativeClientFeatures()) {
            Set<String> disabledKeys = ConfigManager.reconcileMutualExclusion(context);
            if (!disabledKeys.isEmpty()) {
                host.syncUiForKeys(disabledKeys);
            }
        }
        refreshNativeChipStates();
    }

    /**
     * Called right after a TeleVip option is turned ON.
     * In normal mode (Experimental OFF), automatically disables any active native equivalent(s)
     * so only one of the two stays enabled. In Experimental mode (ON), both are allowed together.
     */
    void onTeleVipItemEnabled(ConfigItem item) {
        if (item == null) {
            refreshNativeChipStates();
            return;
        }
        boolean disabledAnyNative = false;
        if (!ConfigManager.isAllowNativeClientFeatures()) {
            List<NativeFeatureTarget> targets = ConfigManager.collectNativeTargets(item);
            for (NativeFeatureTarget target : targets) {
                if (Boolean.TRUE.equals(NativeConfigController.getNativeEnabled(context, target))) {
                    if (NativeConfigController.disableNative(context, target)) {
                        disabledAnyNative = true;
                    }
                }
            }
        }
        refreshNativeChipStates();
        if (disabledAnyNative) {
            ConfigManager.refreshLiveUiForKey(item.getKey());
            host.showToast(
                    Translator.get(Keys.NativeQuickToggledOff, getClientDisplayName()),
                    1600L);
        }
    }

    private void applyNativeChipAppearance(NativeChipHandle handle) {
        if (handle == null || currentPalette == null) return;
        UiDesign.Palette p = currentPalette;
        String clientName = getClientDisplayName();
        if (!handle.jumpable) {
            handle.chipTv.setText(Translator.get(Keys.NativeBuiltInHintNoJump, clientName));
            handle.chipBg.setColor(p.nativeMutedPillBg);
            handle.chipBg.setStroke(0, Color.TRANSPARENT);
            handle.chipTv.setTextColor(p.textMuted);
            return;
        }
        Boolean nativeOn = NativeConfigController.getNativeEnabled(context, handle.target);
        String label;
        int bgColor;
        int borderColor;
        int textColor;
        if (Boolean.TRUE.equals(nativeOn)) {
            label = Translator.get(Keys.NativeBuiltInHintOn, clientName);
            if (ConfigManager.isItemActive(handle.item)) {
                bgColor = p.nativeChipConflictBg;
                borderColor = p.nativeChipConflictBorder;
                textColor = p.nativeChipConflictText;
            } else {
                bgColor = p.nativeChipOnBg;
                borderColor = p.nativeChipOnBorder;
                textColor = p.nativeChipOnText;
            }
        } else if (Boolean.FALSE.equals(nativeOn)) {
            label = Translator.get(Keys.NativeBuiltInHintOff, clientName);
            bgColor = p.nativeChipOffBg;
            borderColor = p.nativeChipOffBorder;
            textColor = p.nativeChipOffText;
        } else {
            label = Translator.get(Keys.NativeBuiltInHint, clientName);
            bgColor = p.nativeChipBg;
            borderColor = p.nativeChipBorder;
            textColor = p.nativeChipText;
        }
        handle.chipTv.setText(label);
        handle.chipBg.setColor(bgColor);
        handle.chipBg.setStroke(Math.max(1, dp(0.75f)), borderColor);
        handle.chipTv.setTextColor(textColor);
        if (handle.chipIcon != null) {
            handle.chipIcon.setColorFilter(textColor);
        }
    }

    private void onNativeItemTapped(NativeChipHandle handle, View chipContainer) {
        if (handle == null) return;
        if (tryQuickToggleNative(handle, chipContainer)) {
            return;
        }
        openNativeSettings(handle);
    }

    private boolean onNativeItemLongPressed(NativeChipHandle handle) {
        if (handle == null || handle.target == null) {
            return false;
        }
        if (!handle.target.isJumpable()) {
            host.showToast(Translator.get(Keys.NativeBuiltInHintNoJump, getClientDisplayName()), 1800L);
            return true;
        }
        openNativeSettings(handle);
        return true;
    }

    private void openNativeSettings(NativeChipHandle handle) {
        String clientName = getClientDisplayName();
        NativeFeatureTarget target = handle.target;
        if (target == null || !target.isJumpable()) {
            host.showToast(Translator.get(Keys.NativeBuiltInHintNoJump, clientName), 1800L);
            return;
        }
        host.hideToastImmediate();
        Activity act = Utils.getCurrentActivity();
        NativeFeatureNavigator.navigate(act, target, clientName);
    }

    private boolean tryQuickToggleNative(NativeChipHandle handle, View chipContainer) {
        if (handle.target == null || handle.target.nativeConfigBinding == null) {
            return false;
        }
        Boolean current = NativeConfigController.getNativeEnabled(context, handle.target);
        if (current == null) {
            return false;
        }
        boolean next = !current;
        if (!NativeConfigController.setNativeEnabled(context, handle.target, next)) {
            return false;
        }
        if (next && !ConfigManager.isAllowNativeClientFeatures()) {
            Set<String> disabledKeys = ConfigManager.disableTeleVipItemsForTarget(handle.target);
            if (!disabledKeys.isEmpty()) {
                host.syncUiForKeys(disabledKeys);
            }
        }
        if (chipContainer != null) {
            chipContainer.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            chipContainer.animate().withEndAction(null).cancel();
            chipContainer.animate().scaleX(0.95f).scaleY(0.95f).setDuration(70)
                    .withEndAction(() -> chipContainer.animate().scaleX(1f).scaleY(1f).setDuration(120).start())
                    .start();
        }
        refreshNativeChipStates();
        ConfigManager.refreshLiveUiForKey(handle.item != null ? handle.item.getKey() : null);
        host.showToast(
                Translator.get(next ? Keys.NativeQuickToggledOn : Keys.NativeQuickToggledOff,
                        getClientDisplayName()),
                1600L);
        return true;
    }

    private String getClientDisplayName() {
        if (cachedClientName == null || cachedClientName.isEmpty()) {
            cachedClientName = ClientManager.getCurrentDisplayName(context);
        }
        return cachedClientName;
    }

    private int dp(float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    private static final class NativeChipHandle {
        final ConfigItem item;
        final NativeFeatureTarget target;
        final TextView chipTv;
        final ImageView chipIcon;
        final GradientDrawable chipBg;
        final boolean jumpable;

        NativeChipHandle(
                ConfigItem item,
                NativeFeatureTarget target,
                TextView chipTv,
                ImageView chipIcon,
                GradientDrawable chipBg,
                boolean jumpable) {
            this.item = item;
            this.target = target;
            this.chipTv = chipTv;
            this.chipIcon = chipIcon;
            this.chipBg = chipBg;
            this.jumpable = jumpable;
        }
    }
}
