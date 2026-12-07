package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.VaultAccountStateBridge;
import com.magiii.televipnext.features.messages.DeletedMessageDetailsSheet;
import com.magiii.televipnext.features.messages.DeletedMessagesConfig;
import com.magiii.televipnext.features.messages.SaveEditsHistory;
import com.magiii.televipnext.features.messages.ShowDeletedMessages;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.settings.NativeFeatureNavigator;
import com.magiii.televipnext.settings.ui.FilterKeywordChips.WrapChipGroup;
import com.magiii.televipnext.ui.RestartTrampolineActivity;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.vault.VaultBackupCodec;
import com.magiii.televipnext.vault.VaultDatabase;
import com.magiii.televipnext.vault.VaultMediaStore;
import com.magiii.televipnext.vault.VaultModels;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.ui.ChatActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Centralized 3-tab Vault bottom sheet for all archived sensitive/private data:
 * <ul>
 *     <li><b>Deleted</b>: archived deleted messages, inline thumbnails, search, per-chat chips, restore to chat DB</li>
 *     <li><b>Edited</b>: archived edit histories, search, per-chat chips, 1-tap full timeline &amp; word/line diff</li>
 *     <li><b>Manage</b>: unified storage overview, portable {@code .zip}/{@code .json} export &amp; import, TTL auto-cleanup, clear controls</li>
 * </ul>
 */
public final class VaultSheet {

    private static final int DANGER_LIGHT = 0xFFD93025;
    private static final int DANGER_DARK = 0xFFFF6B6B;
    private static final int DANGER_BG_LIGHT = 0x1AD93025;
    private static final int DANGER_BG_DARK = 0x26FF6B6B;
    private static final int EDIT_ACCENT = 0xFF7C4DFF;
    private static final int EDIT_ACCENT_SOFT = 0x227C4DFF;
    private static final int PAGE_SIZE = 40;
    private static final int MAX_EXPORT_RECORDS = 10000;

    private VaultSheet() {}

    public static void show(Context ctx, UiDesign.Palette palette, Runnable onChanged) {
        showInternal(ctx, palette, 0L, null, null, onChanged);
    }

    /**
     * Opens the Vault pre-filtered to {@code dialogId}, invoked from {@code ChatActivity}'s
     * 3-dot overflow menu. Users can freely switch between Deleted, Edited, and Manage tabs.
     */
    public static void showForChat(Context ctx, long dialogId, String chatTitle, Object activeChatActivity) {
        showInternal(ctx, null, dialogId, chatTitle, activeChatActivity, null);
    }

    private static void showInternal(
            Context ctx,
            UiDesign.Palette palette,
            final long initialDialogId,
            final String initialChatTitle,
            final Object activeChatActivity,
            final Runnable onChanged) {
        final Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        try {
            final UiDesign.Palette p = palette != null ? palette : UiDesign.Palette.of(Theme.isLight());
            final Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            final boolean rtl = Translator.isRtl();
            final int account = UserConfig.getSelectedAccount();
            final Handler mainHandler = new Handler(Looper.getMainLooper());
            final Runnable[] hideToastHolder = new Runnable[1];
            final Runnable[] pendingDeletedSearch = new Runnable[1];
            final Runnable[] pendingEditedSearch = new Runnable[1];
            final AtomicBoolean dismissed = new AtomicBoolean(false);

            final int initialTab = (!ShowDeletedMessages.isAnyScopeEnabled()
                    && ConfigManager.saveEditsHistory != null
                    && ConfigManager.saveEditsHistory.isEnable()) ? 1 : 0;

            final String headerSub = (initialDialogId != 0L && initialChatTitle != null && !initialChatTitle.isEmpty())
                    ? initialChatTitle : Translator.get(Keys.VaultSubtitle);

            final UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.VaultTitle), headerSub, 0.92f, 780);
            sheet.enableKeyboardInsets();
            final TextView toastView = sheet.attachToastOverlay();
            final LinearLayout content = sheet.content;

            final UiDesign.SegmentedTabBar tabBar = new UiDesign.SegmentedTabBar(
                    activity,
                    new String[]{
                            Translator.get(Keys.VaultTabDeleted),
                            Translator.get(Keys.VaultTabEdited),
                            Translator.get(Keys.VaultTabManage)
                    },
                    p,
                    initialTab);
            LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 40));
            tabLp.setMargins(dp(activity, 14), 0, dp(activity, 14), dp(activity, 10));
            sheet.addPinnedHeader(tabBar, tabLp);

            final LinearLayout deletedContainer = new LinearLayout(activity);
            deletedContainer.setOrientation(LinearLayout.VERTICAL);
            deletedContainer.setVisibility(initialTab == 0 ? View.VISIBLE : View.GONE);

            final LinearLayout editedContainer = new LinearLayout(activity);
            editedContainer.setOrientation(LinearLayout.VERTICAL);
            editedContainer.setVisibility(initialTab == 1 ? View.VISIBLE : View.GONE);

            final LinearLayout manageContainer = new LinearLayout(activity);
            manageContainer.setOrientation(LinearLayout.VERTICAL);
            manageContainer.setVisibility(initialTab == 2 ? View.VISIBLE : View.GONE);

            content.addView(deletedContainer, matchWrap());
            content.addView(editedContainer, matchWrap());
            content.addView(manageContainer, matchWrap());

            final Runnable[] reloadDeleted = new Runnable[1];
            final Runnable[] reloadEdited = new Runnable[1];
            final Runnable[] reloadManage = new Runnable[1];

            final Runnable notifyAllChanged = () -> {
                if (reloadDeleted[0] != null) reloadDeleted[0].run();
                if (reloadEdited[0] != null) reloadEdited[0].run();
                if (reloadManage[0] != null) reloadManage[0].run();
                if (onChanged != null) onChanged.run();
            };

            buildDeletedTab(
                    activity, sheet, p, mediumTf, rtl, account, mainHandler, dismissed,
                    toastView, hideToastHolder, pendingDeletedSearch,
                    initialDialogId, initialChatTitle, activeChatActivity,
                    deletedContainer, reloadDeleted, () -> {
                        if (reloadManage[0] != null) reloadManage[0].run();
                        if (onChanged != null) onChanged.run();
                    });

            buildEditedTab(
                    activity, sheet, p, mediumTf, rtl, account, mainHandler, dismissed,
                    toastView, hideToastHolder, pendingEditedSearch,
                    initialDialogId, initialChatTitle, activeChatActivity,
                    editedContainer, reloadEdited, () -> {
                        if (reloadManage[0] != null) reloadManage[0].run();
                        if (onChanged != null) onChanged.run();
                    });

            buildManageTab(
                    activity, p, mediumTf, rtl, account, mainHandler, dismissed,
                    toastView, hideToastHolder,
                    manageContainer, reloadManage, notifyAllChanged);

            tabBar.setOnTabSelectedListener(index -> {
                deletedContainer.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
                editedContainer.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
                manageContainer.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
                if (index == 0 && reloadDeleted[0] != null) reloadDeleted[0].run();
                else if (index == 1 && reloadEdited[0] != null) reloadEdited[0].run();
                else if (index == 2 && reloadManage[0] != null) reloadManage[0].run();
            });

            sheet.dialog.setOnDismissListener(d -> {
                dismissed.set(true);
                UiFilePicker.clearPendingCallback();
                if (pendingDeletedSearch[0] != null) {
                    mainHandler.removeCallbacks(pendingDeletedSearch[0]);
                    pendingDeletedSearch[0] = null;
                }
                if (pendingEditedSearch[0] != null) {
                    mainHandler.removeCallbacks(pendingEditedSearch[0]);
                    pendingEditedSearch[0] = null;
                }
                if (hideToastHolder[0] != null) {
                    mainHandler.removeCallbacks(hideToastHolder[0]);
                    hideToastHolder[0] = null;
                }
            });

            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    /**
     * Jumps directly to {@code msgId} inside {@code dialogId}: scrolls immediately when already inside
     * the target {@code ChatActivity}, or opens a new {@code ChatActivity(Bundle)} fragment otherwise.
     */
    public static boolean jumpToMessage(Activity activity, Object activeChatActivity, long dialogId, int msgId) {
        if (activity == null || activity.isFinishing() || dialogId == 0L || msgId <= 0) return false;
        try {
            if (activeChatActivity != null
                    && ShowDeletedMessages.extractChatActivityDialogId(activeChatActivity) == dialogId) {
                new ChatActivity(activeChatActivity).scrollToMessageId(msgId, 0, true, 0, true, 0);
                return true;
            }
            Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
            if (chatCls == null) return false;
            Constructor<?> ctor = chatCls.getDeclaredConstructor(Bundle.class);
            ctor.setAccessible(true);
            Bundle args = new Bundle();
            if (dialogId > 0L) {
                if ((dialogId & 0x4000000000000000L) != 0L) {
                    args.putInt("enc_id", (int) (dialogId & 0xFFFFFFFFL));
                } else {
                    args.putLong("user_id", dialogId);
                }
            } else {
                args.putLong("chat_id", -dialogId);
            }
            args.putInt("message_id", msgId);
            Object fragment = ctor.newInstance(args);
            return NativeFeatureNavigator.presentFragment(activity, fragment, false, false);
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    // =========================================================================
    // TAB 0: DELETED MESSAGES
    // =========================================================================

    private static void buildDeletedTab(
            final Activity activity,
            final UiBottomSheet sheet,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable[] pendingSearch,
            final long initialDialogId,
            final String initialChatTitle,
            final Object activeChatActivity,
            final LinearLayout parent,
            final Runnable[] reloadHolder,
            final Runnable onDataChanged) {

        final long[] selectedDialogId = {initialDialogId};
        final String[] searchQuery = {""};
        final int[] currentLimit = {PAGE_SIZE};
        final AtomicInteger reloadGen = new AtomicInteger(0);

        // Compact header summary + Restore to Chat DB action
        LinearLayout headerCard = createCard(activity, p);
        headerCard.setOrientation(LinearLayout.HORIZONTAL);
        headerCard.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        headerCard.setGravity(Gravity.CENTER_VERTICAL);
        headerCard.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11));

        final TextView statsTv = new TextView(activity);
        statsTv.setTextColor(p.textSecondary);
        statsTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statsTv.setTypeface(mediumTf);
        statsTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        statsTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        statsTv.setText(String.format(Locale.getDefault(), Translator.get(Keys.DeletedStatsFormat), 0, 0, "0 KB"));
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stLp.setMarginEnd(dp(activity, 8));
        headerCard.addView(statsTv, stLp);

        TextView restoreBtn = createMiniActionPill(activity, p, mediumTf,
                Translator.get(Keys.DeletedRestoreChat), p.nativeChipOnText, p.nativeChipOnBg);
        headerCard.addView(restoreBtn, wrapWrap());
        parent.addView(headerCard, matchWrap());

        // Search box
        EditText searchEt = UiDialog.createEditText(activity, Translator.get(Keys.DeletedSearchHint), InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams searchLp = matchWrap();
        searchLp.topMargin = dp(activity, 10);
        parent.addView(searchEt, searchLp);

        // Dialog filter chips
        HorizontalScrollView chipsScroll = new HorizontalScrollView(activity);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout chipsRow = new LinearLayout(activity);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        chipsScroll.addView(chipsRow, wrapWrap());
        LinearLayout.LayoutParams chipsLp = matchWrap();
        chipsLp.topMargin = dp(activity, 10);
        parent.addView(chipsScroll, chipsLp);

        // Contextual "Clear This Chat" row
        final LinearLayout chatClearBar = new LinearLayout(activity);
        chatClearBar.setOrientation(LinearLayout.HORIZONTAL);
        chatClearBar.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        chatClearBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams ccLp = matchWrap();
        ccLp.topMargin = dp(activity, 8);
        final int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;
        final int dangerBg = p.light ? DANGER_BG_LIGHT : DANGER_BG_DARK;
        TextView clearChatBtn = createMiniActionPill(activity, p, mediumTf,
                Translator.get(Keys.DeletedClearThisChat), dangerFg, dangerBg);
        chatClearBar.addView(clearChatBtn, wrapWrap());
        parent.addView(chatClearBar, ccLp);

        // Entries list
        final LinearLayout listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = matchWrap();
        listLp.topMargin = dp(activity, 10);
        parent.addView(listContainer, listLp);

        final Runnable reload = () -> {
            final int myGen = reloadGen.incrementAndGet();
            MessageStorage.getStorage().post(() -> {
                if (myGen != reloadGen.get()) return;
                VaultDatabase db = VaultDatabase.getInstance();
                final VaultModels.VaultStats stats = db != null
                        ? db.getStats(account)
                        : new VaultModels.VaultStats(0, 0, 0, 0, 0, 0L, 0L);
                final List<VaultModels.DialogSummary> dialogs = db != null
                        ? db.listDeletedDialogs(account) : new ArrayList<>();
                final List<VaultModels.DeletedEntry> entries = db != null
                        ? db.listDeletedEntries(account, selectedDialogId[0], searchQuery[0], currentLimit[0], 0)
                        : new ArrayList<>();

                mainHandler.post(() -> {
                    if (dismissed.get() || activity.isFinishing() || myGen != reloadGen.get()) return;
                    statsTv.setText(String.format(Locale.getDefault(),
                            Translator.get(Keys.DeletedStatsFormat),
                            stats.deletedCount,
                            stats.deletedDialogs,
                            formatSize(stats.totalBytes())));

                    chipsRow.removeAllViews();
                    addFilterChip(activity, p, mediumTf, chipsRow,
                            Translator.get(Keys.DeletedFilterAll) + " (" + stats.deletedCount + ")",
                            selectedDialogId[0] == 0L,
                            () -> {
                                selectedDialogId[0] = 0L;
                                currentLimit[0] = PAGE_SIZE;
                                if (reloadHolder[0] != null) reloadHolder[0].run();
                            });

                    boolean selectedStillPresent = (selectedDialogId[0] == 0L);
                    for (VaultModels.DialogSummary ds : dialogs) {
                        if (ds.dialogId == selectedDialogId[0]) selectedStillPresent = true;
                        String label = trimChipTitle(ds.dialogTitle, ds.dialogId);
                        final long did = ds.dialogId;
                        addFilterChip(activity, p, mediumTf, chipsRow,
                                label + " (" + ds.count + ")",
                                selectedDialogId[0] == did,
                                () -> {
                                    selectedDialogId[0] = did;
                                    currentLimit[0] = PAGE_SIZE;
                                    if (reloadHolder[0] != null) reloadHolder[0].run();
                                });
                    }
                    if (!selectedStillPresent && selectedDialogId[0] != 0L) {
                        if (selectedDialogId[0] == initialDialogId) {
                            addFilterChip(activity, p, mediumTf, chipsRow,
                                    trimChipTitle(initialChatTitle, initialDialogId) + " (0)", true, () -> {});
                        } else {
                            selectedDialogId[0] = 0L;
                            if (reloadHolder[0] != null) {
                                reloadHolder[0].run();
                                return;
                            }
                        }
                    }
                    chatClearBar.setVisibility(selectedDialogId[0] != 0L && selectedStillPresent ? View.VISIBLE : View.GONE);

                    listContainer.removeAllViews();
                    if (entries.isEmpty()) {
                        listContainer.addView(buildEmptyCard(
                                activity, p, mediumTf,
                                Translator.get(Keys.DeletedArchiveEmpty),
                                Translator.get(Keys.DeletedArchiveEmptyHint)), matchWrap());
                    } else {
                        SimpleDateFormat timeFmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
                        int badgeColor = DeletedMessagesConfig.resolveActiveBadgeColor();
                        for (int i = 0; i < entries.size(); i++) {
                            View card = buildDeletedEntryCard(
                                    activity, sheet, p, mediumTf, rtl, entries.get(i), timeFmt, badgeColor,
                                    activeChatActivity, mainHandler, dismissed, reloadGen, myGen,
                                    toastView, hideToastHolder, () -> {
                                        if (reloadHolder[0] != null) reloadHolder[0].run();
                                        onDataChanged.run();
                                    });
                            LinearLayout.LayoutParams lp = matchWrap();
                            if (i > 0) lp.topMargin = dp(activity, 8);
                            listContainer.addView(card, lp);
                        }
                        if (entries.size() >= currentLimit[0]) {
                            TextView moreBtn = createMiniActionPill(activity, p, mediumTf,
                                    Translator.get(Keys.DeletedLoadMore), p.accentBlue, p.accentSoft);
                            moreBtn.setOnClickListener(v -> {
                                currentLimit[0] += PAGE_SIZE;
                                if (reloadHolder[0] != null) reloadHolder[0].run();
                            });
                            LinearLayout.LayoutParams moreLp = matchWrap();
                            moreLp.topMargin = dp(activity, 10);
                            moreBtn.setMinimumHeight(dp(activity, 38));
                            listContainer.addView(moreBtn, moreLp);
                        }
                    }
                });
            });
        };
        reloadHolder[0] = reload;

        searchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery[0] = s != null ? s.toString().trim() : "";
                currentLimit[0] = PAGE_SIZE;
                if (pendingSearch[0] != null) mainHandler.removeCallbacks(pendingSearch[0]);
                pendingSearch[0] = reload;
                mainHandler.postDelayed(reload, 180L);
            }
        });

        clearChatBtn.setOnClickListener(v -> {
            final long targetDialog = selectedDialogId[0];
            if (targetDialog == 0L) return;
            new UiDialog.Builder(activity)
                    .setTitle(Translator.get(Keys.DeletedClearThisChat))
                    .setMessage(Translator.get(Keys.ClearDeletedConfirm))
                    .setPositiveButton(Translator.get(Keys.ClearAction), () ->
                            MessageStorage.clearDialogDeletedMessages(
                                    MessagesStorage.getInstance(account), targetDialog, count -> {
                                        if (dismissed.get()) return;
                                        selectedDialogId[0] = 0L;
                                        String msg = count > 0
                                                ? String.format(Locale.getDefault(), Translator.get(Keys.ClearedDeletedCount), count)
                                                : Translator.get(Keys.NoDeletedMessages);
                                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                                        reload.run();
                                        onDataChanged.run();
                                    }))
                    .setNegativeButton(Translator.get(Keys.Cancel), null)
                    .show();
        });

        restoreBtn.setOnClickListener(v -> MessageStorage.restoreArchivedMessagesToStorage(
                MessagesStorage.getInstance(account),
                selectedDialogId[0],
                count -> {
                    if (dismissed.get()) return;
                    String msg = count > 0
                            ? String.format(Locale.getDefault(), Translator.get(Keys.DeletedRestoredCount), count)
                            : Translator.get(Keys.DeletedNothingToRestore);
                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                }));

        reload.run();
    }

    private static View buildDeletedEntryCard(
            final Activity activity,
            final UiBottomSheet sheet,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final VaultModels.DeletedEntry entry,
            final SimpleDateFormat timeFmt,
            final int badgeColor,
            final Object activeChatActivity,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final AtomicInteger reloadGen,
            final int myGen,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onEntryChanged) {

        final boolean canJump = entry.dialogId != 0L && entry.msgId > 0;
        final Runnable onJump = canJump ? () -> {
            sheet.dismiss();
            jumpToMessage(activity, activeChatActivity, entry.dialogId, entry.msgId);
        } : null;

        LinearLayout card = createCard(activity, p);
        card.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 10));
        card.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, p.cardRadiusDp)));
        card.setOnClickListener(v -> DeletedMessageDetailsSheet.showEntry(activity, entry, onEntryChanged, onJump));

        LinearLayout topRow = new LinearLayout(activity);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        String chatLabel = !entry.dialogTitle.isEmpty() ? entry.dialogTitle : ("ID " + entry.dialogId);
        TextView chatTv = new TextView(activity);
        chatTv.setText(chatLabel);
        chatTv.setTextColor(p.textPrimary);
        chatTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        chatTv.setTypeface(mediumTf);
        chatTv.setSingleLine(true);
        chatTv.setEllipsize(TextUtils.TruncateAt.END);
        chatTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        chatTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams chatLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        chatLp.setMarginEnd(dp(activity, 8));
        topRow.addView(chatTv, chatLp);

        String timeText = timeFmt.format(new Date(entry.deletedAtMs));
        String delta = DeletedMessagesConfig.formatDeletionDelta(entry.sentAtSec, entry.deletedAtMs);
        if (!delta.isEmpty()) timeText = timeText + " \u00B7 +" + delta;
        topRow.addView(createBadgePill(activity, mediumTf, timeText, badgeColor,
                (badgeColor & 0x00FFFFFF) | 0x22000000), wrapWrap());
        card.addView(topRow, matchWrap());

        boolean hasSavedMedia = VaultMediaStore.hasSavedFile(entry.mediaPath);
        LinearLayout subRow = new LinearLayout(activity);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(activity, 3);

        StringBuilder subSb = new StringBuilder();
        if (!entry.senderName.isEmpty() && !entry.senderName.equals(entry.dialogTitle)) {
            subSb.append(entry.senderName).append(" \u00B7 ");
        }
        subSb.append('#').append(entry.msgId);
        if (!entry.mediaSummary.isEmpty()) {
            subSb.append(" \u00B7 ").append(entry.mediaSummary);
        }
        TextView subTv = new TextView(activity);
        subTv.setText(subSb.toString());
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        subRow.addView(subTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (hasSavedMedia) {
            TextView mediaPill = createBadgePill(activity, mediumTf,
                    Translator.get(Keys.DeletedMediaSaved), p.accentBlue, p.accentSoft);
            LinearLayout.LayoutParams mpLp = wrapWrap();
            mpLp.setMarginStart(dp(activity, 6));
            subRow.addView(mediaPill, mpLp);
        }
        card.addView(subRow, subLp);

        TextView bodyTv = new TextView(activity);
        if (!entry.messageText.isEmpty()) {
            bodyTv.setText(entry.messageText);
            bodyTv.setTextColor(p.textPrimary);
        } else {
            bodyTv.setText(!entry.mediaSummary.isEmpty() ? entry.mediaSummary : Translator.get(Keys.DeletedNoText));
            bodyTv.setTextColor(p.textMuted);
        }
        bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        bodyTv.setMaxLines(4);
        bodyTv.setEllipsize(TextUtils.TruncateAt.END);
        bodyTv.setLineSpacing(dp(activity, 1.5f), 1f);
        bodyTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        bodyTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        if (hasSavedMedia && VaultMediaStore.isImageFile(entry.mediaPath)) {
            LinearLayout bodyRow = new LinearLayout(activity);
            bodyRow.setOrientation(LinearLayout.HORIZONTAL);
            bodyRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            bodyRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams brLp = matchWrap();
            brLp.topMargin = dp(activity, 6);

            final ImageView thumb = new ImageView(activity);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable thBg = new GradientDrawable();
            thBg.setColor(p.nativeMutedPillBg);
            thBg.setCornerRadius(dp(activity, 8));
            thumb.setBackground(thBg);
            thumb.setClipToOutline(true);
            LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(dp(activity, 44), dp(activity, 44));
            thLp.setMarginEnd(dp(activity, 10));
            bodyRow.addView(thumb, thLp);
            bodyRow.addView(bodyTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(bodyRow, brLp);

            final String imgPath = entry.mediaPath;
            MessageStorage.getStorage().post(() -> {
                if (dismissed.get() || myGen != reloadGen.get()) return;
                final Bitmap bmp = VaultMediaStore.decodeSampledBitmap(imgPath, 128);
                if (bmp == null) return;
                mainHandler.post(() -> {
                    if (dismissed.get() || activity.isFinishing() || myGen != reloadGen.get()) {
                        bmp.recycle();
                        return;
                    }
                    thumb.setImageBitmap(bmp);
                });
            });
        } else {
            LinearLayout.LayoutParams bodyLp = matchWrap();
            bodyLp.topMargin = dp(activity, 6);
            card.addView(bodyTv, bodyLp);
        }

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footLp = matchWrap();
        footLp.topMargin = dp(activity, 8);

        if (onJump != null) {
            TextView jumpTv = createTextAction(activity, p, mediumTf,
                    Translator.get(Keys.DeletedJumpToMessage), p.nativeChipOnText);
            jumpTv.setOnClickListener(v -> onJump.run());
            LinearLayout.LayoutParams jLp = wrapWrap();
            jLp.setMarginEnd(dp(activity, 8));
            footer.addView(jumpTv, jLp);
        }

        final String copyPayload = !entry.messageText.isEmpty() ? entry.messageText : entry.mediaSummary;
        if (!copyPayload.isEmpty()) {
            TextView copyTv = createTextAction(activity, p, mediumTf, Translator.get(Keys.CopyAction), p.accentBlue);
            copyTv.setOnClickListener(v -> {
                copyToClipboard(activity, copyPayload);
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, Translator.get(Keys.FilterCopiedToClipboard));
            });
            LinearLayout.LayoutParams cLp = wrapWrap();
            cLp.setMarginEnd(dp(activity, 8));
            footer.addView(copyTv, cLp);
        }

        int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;
        TextView delTv = createTextAction(activity, p, mediumTf, Translator.get(Keys.DeleteLocally), dangerFg);
        delTv.setOnClickListener(v -> {
            long chId = (entry.isChannel && entry.dialogId < 0L) ? -entry.dialogId : 0L;
            MessageStorage.deleteLocalMessage(
                    MessagesStorage.getInstance(entry.account),
                    entry.dialogId,
                    chId,
                    entry.msgId,
                    onEntryChanged);
        });
        footer.addView(delTv, wrapWrap());
        card.addView(footer, footLp);
        return card;
    }

    // =========================================================================
    // TAB 1: EDITED MESSAGES
    // =========================================================================

    private static void buildEditedTab(
            final Activity activity,
            final UiBottomSheet sheet,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable[] pendingSearch,
            final long initialDialogId,
            final String initialChatTitle,
            final Object activeChatActivity,
            final LinearLayout parent,
            final Runnable[] reloadHolder,
            final Runnable onDataChanged) {

        final long[] selectedDialogId = {initialDialogId};
        final String[] searchQuery = {""};
        final int[] currentLimit = {PAGE_SIZE};
        final AtomicInteger reloadGen = new AtomicInteger(0);

        // Compact header summary card
        LinearLayout headerCard = createCard(activity, p);
        headerCard.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11));
        final TextView statsTv = new TextView(activity);
        statsTv.setTextColor(p.textSecondary);
        statsTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statsTv.setTypeface(mediumTf);
        statsTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        statsTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        statsTv.setText(String.format(Locale.getDefault(), Translator.get(Keys.VaultEditedStatsFormat), 0, 0, 0));
        headerCard.addView(statsTv, matchWrap());
        parent.addView(headerCard, matchWrap());

        // Search box
        EditText searchEt = UiDialog.createEditText(activity, Translator.get(Keys.VaultEditedSearchHint), InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams searchLp = matchWrap();
        searchLp.topMargin = dp(activity, 10);
        parent.addView(searchEt, searchLp);

        // Dialog filter chips
        HorizontalScrollView chipsScroll = new HorizontalScrollView(activity);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout chipsRow = new LinearLayout(activity);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        chipsScroll.addView(chipsRow, wrapWrap());
        LinearLayout.LayoutParams chipsLp = matchWrap();
        chipsLp.topMargin = dp(activity, 10);
        parent.addView(chipsScroll, chipsLp);

        // Contextual "Clear This Chat" row
        final LinearLayout chatClearBar = new LinearLayout(activity);
        chatClearBar.setOrientation(LinearLayout.HORIZONTAL);
        chatClearBar.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        chatClearBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams ccLp = matchWrap();
        ccLp.topMargin = dp(activity, 8);
        final int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;
        final int dangerBg = p.light ? DANGER_BG_LIGHT : DANGER_BG_DARK;
        TextView clearChatBtn = createMiniActionPill(activity, p, mediumTf,
                Translator.get(Keys.DeletedClearThisChat), dangerFg, dangerBg);
        chatClearBar.addView(clearChatBtn, wrapWrap());
        parent.addView(chatClearBar, ccLp);

        // Edited list
        final LinearLayout listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = matchWrap();
        listLp.topMargin = dp(activity, 10);
        parent.addView(listContainer, listLp);

        final Runnable reload = () -> {
            final int myGen = reloadGen.incrementAndGet();
            MessageStorage.getStorage().post(() -> {
                if (myGen != reloadGen.get()) return;
                VaultDatabase db = VaultDatabase.getInstance();
                final VaultModels.VaultStats stats = db != null
                        ? db.getStats(account)
                        : new VaultModels.VaultStats(0, 0, 0, 0, 0, 0L, 0L);
                final List<VaultModels.DialogSummary> dialogs = db != null
                        ? db.listEditedDialogs(account) : new ArrayList<>();
                final List<VaultModels.EditedMessageSummary> items = db != null
                        ? db.listEditedMessages(account, selectedDialogId[0], searchQuery[0], currentLimit[0], 0)
                        : new ArrayList<>();

                mainHandler.post(() -> {
                    if (dismissed.get() || activity.isFinishing() || myGen != reloadGen.get()) return;
                    statsTv.setText(String.format(Locale.getDefault(),
                            Translator.get(Keys.VaultEditedStatsFormat),
                            stats.editedMessageCount,
                            stats.editedVersionCount,
                            stats.editedDialogs));

                    chipsRow.removeAllViews();
                    addFilterChip(activity, p, mediumTf, chipsRow,
                            Translator.get(Keys.DeletedFilterAll) + " (" + stats.editedMessageCount + ")",
                            selectedDialogId[0] == 0L,
                            () -> {
                                selectedDialogId[0] = 0L;
                                currentLimit[0] = PAGE_SIZE;
                                if (reloadHolder[0] != null) reloadHolder[0].run();
                            });

                    boolean selectedStillPresent = (selectedDialogId[0] == 0L);
                    for (VaultModels.DialogSummary ds : dialogs) {
                        if (ds.dialogId == selectedDialogId[0]) selectedStillPresent = true;
                        String label = trimChipTitle(ds.dialogTitle, ds.dialogId);
                        final long did = ds.dialogId;
                        addFilterChip(activity, p, mediumTf, chipsRow,
                                label + " (" + ds.count + ")",
                                selectedDialogId[0] == did,
                                () -> {
                                    selectedDialogId[0] = did;
                                    currentLimit[0] = PAGE_SIZE;
                                    if (reloadHolder[0] != null) reloadHolder[0].run();
                                });
                    }
                    if (!selectedStillPresent && selectedDialogId[0] != 0L) {
                        if (selectedDialogId[0] == initialDialogId) {
                            addFilterChip(activity, p, mediumTf, chipsRow,
                                    trimChipTitle(initialChatTitle, initialDialogId) + " (0)", true, () -> {});
                        } else {
                            selectedDialogId[0] = 0L;
                            if (reloadHolder[0] != null) {
                                reloadHolder[0].run();
                                return;
                            }
                        }
                    }
                    chatClearBar.setVisibility(selectedDialogId[0] != 0L && selectedStillPresent ? View.VISIBLE : View.GONE);

                    listContainer.removeAllViews();
                    if (items.isEmpty()) {
                        listContainer.addView(buildEmptyCard(
                                activity, p, mediumTf,
                                Translator.get(Keys.VaultEditedEmpty),
                                Translator.get(Keys.VaultEditedEmptyHint)), matchWrap());
                    } else {
                        SimpleDateFormat timeFmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
                        for (int i = 0; i < items.size(); i++) {
                            View card = buildEditedEntryCard(
                                    activity, sheet, p, mediumTf, rtl, items.get(i), timeFmt,
                                    activeChatActivity, mainHandler, dismissed, toastView, hideToastHolder, () -> {
                                        if (reloadHolder[0] != null) reloadHolder[0].run();
                                        onDataChanged.run();
                                    });
                            LinearLayout.LayoutParams lp = matchWrap();
                            if (i > 0) lp.topMargin = dp(activity, 8);
                            listContainer.addView(card, lp);
                        }
                        if (items.size() >= currentLimit[0]) {
                            TextView moreBtn = createMiniActionPill(activity, p, mediumTf,
                                    Translator.get(Keys.DeletedLoadMore), p.accentBlue, p.accentSoft);
                            moreBtn.setOnClickListener(v -> {
                                currentLimit[0] += PAGE_SIZE;
                                if (reloadHolder[0] != null) reloadHolder[0].run();
                            });
                            LinearLayout.LayoutParams moreLp = matchWrap();
                            moreLp.topMargin = dp(activity, 10);
                            moreBtn.setMinimumHeight(dp(activity, 38));
                            listContainer.addView(moreBtn, moreLp);
                        }
                    }
                });
            });
        };
        reloadHolder[0] = reload;

        searchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery[0] = s != null ? s.toString().trim() : "";
                currentLimit[0] = PAGE_SIZE;
                if (pendingSearch[0] != null) mainHandler.removeCallbacks(pendingSearch[0]);
                pendingSearch[0] = reload;
                mainHandler.postDelayed(reload, 180L);
            }
        });

        clearChatBtn.setOnClickListener(v -> {
            final long targetDialog = selectedDialogId[0];
            if (targetDialog == 0L) return;
            new UiDialog.Builder(activity)
                    .setTitle(Translator.get(Keys.DeletedClearThisChat))
                    .setMessage(Translator.get(Keys.VaultClearEditedConfirm))
                    .setPositiveButton(Translator.get(Keys.ClearAction), () ->
                            MessageStorage.getStorage().post(() -> {
                                VaultDatabase db = VaultDatabase.getInstance();
                                int removed = db != null ? db.deleteEditedDialogEntries(account, targetDialog) : 0;
                                mainHandler.post(() -> {
                                    if (dismissed.get()) return;
                                    selectedDialogId[0] = 0L;
                                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                            String.format(Locale.getDefault(), Translator.get(Keys.VaultClearedCount), removed));
                                    reload.run();
                                    onDataChanged.run();
                                });
                            }))
                    .setNegativeButton(Translator.get(Keys.Cancel), null)
                    .show();
        });

        reload.run();
    }

    private static View buildEditedEntryCard(
            final Activity activity,
            final UiBottomSheet sheet,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final VaultModels.EditedMessageSummary item,
            final SimpleDateFormat timeFmt,
            final Object activeChatActivity,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onEntryChanged) {

        final boolean canJump = item.dialogId != 0L && item.msgId > 0;
        final Runnable onJump = canJump ? () -> {
            sheet.dismiss();
            jumpToMessage(activity, activeChatActivity, item.dialogId, item.msgId);
        } : null;

        LinearLayout card = createCard(activity, p);
        card.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 10));
        card.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, p.cardRadiusDp)));
        card.setOnClickListener(v -> SaveEditsHistory.openEditHistory(
                activity, item.account, item.dialogId, item.msgId, null, 0L, onJump));

        // Top row: Chat Title + Edit count pill + timestamp
        LinearLayout topRow = new LinearLayout(activity);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        String chatLabel = !item.dialogTitle.isEmpty() ? item.dialogTitle : ("ID " + item.dialogId);
        TextView chatTv = new TextView(activity);
        chatTv.setText(chatLabel);
        chatTv.setTextColor(p.textPrimary);
        chatTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        chatTv.setTypeface(mediumTf);
        chatTv.setSingleLine(true);
        chatTv.setEllipsize(TextUtils.TruncateAt.END);
        chatTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        chatTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams chatLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        chatLp.setMarginEnd(dp(activity, 8));
        topRow.addView(chatTv, chatLp);

        String badgeText = String.format(Locale.getDefault(), Translator.get(Keys.VaultEditCountBadge), item.editCount)
                + " \u00B7 " + timeFmt.format(new Date(item.latestEditedAtMs));
        topRow.addView(createBadgePill(activity, mediumTf, badgeText, EDIT_ACCENT, EDIT_ACCENT_SOFT), wrapWrap());
        card.addView(topRow, matchWrap());

        // Sub row: Sender + #msgId
        StringBuilder subSb = new StringBuilder();
        if (!item.senderName.isEmpty() && !item.senderName.equals(item.dialogTitle)) {
            subSb.append(item.senderName).append(" \u00B7 ");
        }
        subSb.append('#').append(item.msgId);
        TextView subTv = new TextView(activity);
        subTv.setText(subSb.toString());
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(activity, 3);
        card.addView(subTv, subLp);

        // Previous snippet (compact muted preview)
        if (!item.previousText.isEmpty()) {
            TextView prevTv = new TextView(activity);
            prevTv.setText("\u2212 " + item.previousText.replace('\n', ' '));
            prevTv.setTextColor(p.textMuted);
            prevTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            prevTv.setSingleLine(true);
            prevTv.setEllipsize(TextUtils.TruncateAt.END);
            prevTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            prevTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams pvLp = matchWrap();
            pvLp.topMargin = dp(activity, 6);
            card.addView(prevTv, pvLp);
        }

        // Latest text (or previous if currentText wasn't recorded)
        String mainText = !item.latestText.isEmpty() ? item.latestText : item.previousText;
        TextView bodyTv = new TextView(activity);
        bodyTv.setText(mainText);
        bodyTv.setTextColor(p.textPrimary);
        bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        bodyTv.setMaxLines(3);
        bodyTv.setEllipsize(TextUtils.TruncateAt.END);
        bodyTv.setLineSpacing(dp(activity, 1.5f), 1f);
        bodyTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        bodyTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams bodyLp = matchWrap();
        bodyLp.topMargin = dp(activity, 3);
        card.addView(bodyTv, bodyLp);

        // Footer micro-actions: Jump | Copy | Delete
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footLp = matchWrap();
        footLp.topMargin = dp(activity, 8);

        if (onJump != null) {
            TextView jumpTv = createTextAction(activity, p, mediumTf,
                    Translator.get(Keys.DeletedJumpToMessage), p.nativeChipOnText);
            jumpTv.setOnClickListener(v -> onJump.run());
            LinearLayout.LayoutParams jLp = wrapWrap();
            jLp.setMarginEnd(dp(activity, 8));
            footer.addView(jumpTv, jLp);
        }

        if (!mainText.isEmpty()) {
            TextView copyTv = createTextAction(activity, p, mediumTf, Translator.get(Keys.CopyAction), p.accentBlue);
            copyTv.setOnClickListener(v -> {
                copyToClipboard(activity, mainText);
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, Translator.get(Keys.FilterCopiedToClipboard));
            });
            LinearLayout.LayoutParams cLp = wrapWrap();
            cLp.setMarginEnd(dp(activity, 8));
            footer.addView(copyTv, cLp);
        }

        int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;
        TextView delTv = createTextAction(activity, p, mediumTf, Translator.get(Keys.DeleteLocally), dangerFg);
        delTv.setOnClickListener(v -> MessageStorage.getStorage().post(() -> {
            VaultDatabase db = VaultDatabase.getInstance();
            if (db != null) db.deleteEditedMessage(item.account, item.dialogId, item.msgId);
            mainHandler.post(() -> {
                if (!dismissed.get()) onEntryChanged.run();
            });
        }));
        footer.addView(delTv, wrapWrap());
        card.addView(footer, footLp);
        return card;
    }

    // =========================================================================
    // TAB 2: MANAGE (STORAGE, EXPORT/IMPORT, TTL, DANGER ZONE)
    // =========================================================================

    private static void buildManageTab(
            final Activity activity,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final LinearLayout parent,
            final Runnable[] reloadHolder,
            final Runnable onVaultMutated) {

        final boolean[] includeDeleted = {true};
        final boolean[] includeEdited = {true};
        final boolean[] includeMedia = {true};
        final boolean[] includeAccountState = {true};
        final AtomicBoolean ioBusy = new AtomicBoolean(false);

        // 1. Storage Overview Card
        LinearLayout storageCard = createCard(activity, p);
        storageCard.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
        storageCard.addView(createSectionCaption(activity, p, mediumTf, rtl, Translator.get(Keys.VaultSectionStorage)), matchWrap());

        final TextView delStatVal = addStatRow(activity, storageCard, p, mediumTf, rtl, Translator.get(Keys.VaultTabDeleted), "0");
        final TextView editStatVal = addStatRow(activity, storageCard, p, mediumTf, rtl, Translator.get(Keys.VaultTabEdited), "0");
        final TextView accStateStatVal = addStatRow(activity, storageCard, p, mediumTf, rtl, Translator.get(Keys.VaultAccountState), "0");
        final TextView dbSizeVal = addStatRow(activity, storageCard, p, mediumTf, rtl, Translator.get(Keys.VaultStorageDb), "0 KB");
        final TextView mediaSizeVal = addStatRow(activity, storageCard, p, mediumTf, rtl, Translator.get(Keys.VaultStorageMedia), "0 KB");
        final TextView totalSizeVal = addStatRow(activity, storageCard, p, mediumTf, rtl, Translator.get(Keys.VaultStorageTotal), "0 KB");
        totalSizeVal.setTextColor(p.accentBlue);
        parent.addView(storageCard, matchWrap());

        // 2. Backup & Restore Card (.zip + .json)
        LinearLayout backupCard = createCard(activity, p);
        LinearLayout.LayoutParams bcLp = matchWrap();
        bcLp.topMargin = dp(activity, 12);

        TextView backupHeader = createSectionCaption(activity, p, mediumTf, rtl, Translator.get(Keys.VaultSectionBackup));
        backupHeader.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 6));
        backupCard.addView(backupHeader, matchWrap());

        final View[] mediaRowHolder = new View[1];
        backupCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.VaultIncludeDeleted), null, true, v -> {
                    includeDeleted[0] = v;
                    if (mediaRowHolder[0] != null) {
                        mediaRowHolder[0].setEnabled(v);
                        mediaRowHolder[0].setClickable(v);
                        mediaRowHolder[0].setAlpha(v ? 1f : 0.45f);
                    }
                }));
        backupCard.addView(CreditsSheet.createDivider(activity, p));
        backupCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.VaultIncludeEdited), null, true, v -> includeEdited[0] = v));
        backupCard.addView(CreditsSheet.createDivider(activity, p));
        View mediaRow = buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.VaultIncludeMedia),
                Translator.get(Keys.VaultIncludeMediaDesc),
                true, v -> includeMedia[0] = v);
        mediaRowHolder[0] = mediaRow;
        backupCard.addView(mediaRow);
        backupCard.addView(CreditsSheet.createDivider(activity, p));
        backupCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.VaultIncludeAccountState),
                Translator.get(Keys.VaultIncludeAccountStateDesc),
                true, v -> includeAccountState[0] = v));

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        btnRow.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 14));

        TextView exportBtn = createMiniActionPill(activity, p, mediumTf,
                Translator.get(Keys.VaultExportBtn), Color.WHITE, p.accentBlue);
        exportBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        TextView importBtn = createMiniActionPill(activity, p, mediumTf,
                Translator.get(Keys.VaultImportBtn), p.textPrimary, p.nativeMutedPillBg);
        importBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);

        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);
        exLp.setMarginEnd(dp(activity, 8));
        btnRow.addView(exportBtn, exLp);
        btnRow.addView(importBtn, new LinearLayout.LayoutParams(0, dp(activity, 42), 1f));
        backupCard.addView(btnRow, matchWrap());
        parent.addView(backupCard, bcLp);

        // 3. Auto-Cleanup TTL Card
        LinearLayout ttlCard = createCard(activity, p);
        ttlCard.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
        LinearLayout.LayoutParams ttlCardLp = matchWrap();
        ttlCardLp.topMargin = dp(activity, 12);
        ttlCard.addView(createSectionCaption(activity, p, mediumTf, rtl, Translator.get(Keys.DeletedAutoCleanup)), matchWrap());

        final WrapChipGroup ttlGroup = new WrapChipGroup(activity, 8f, 8f, rtl);
        LinearLayout.LayoutParams tgLp = matchWrap();
        tgLp.topMargin = dp(activity, 10);
        ttlCard.addView(ttlGroup, tgLp);

        final Runnable[] renderTtl = new Runnable[1];
        renderTtl[0] = () -> {
            int curTtl = DeletedMessagesConfig.getTtlDays();
            ttlGroup.removeAllViews();
            for (final int days : DeletedMessagesConfig.TTL_PRESET_DAYS) {
                String lbl = days <= 0
                        ? Translator.get(Keys.DeletedTtlNever)
                        : String.format(Locale.getDefault(), Translator.get(Keys.DeletedTtlDays), days);
                TextView chip = createSelectableChip(activity, p, mediumTf, lbl, curTtl == days);
                chip.setOnClickListener(v -> {
                    DeletedMessagesConfig.setTtlDays(days);
                    renderTtl[0].run();
                    if (days > 0) {
                        MessageStorage.getStorage().post(() -> {
                            VaultDatabase db = VaultDatabase.getInstance();
                            if (db != null) db.pruneExpired(days);
                            mainHandler.post(onVaultMutated);
                        });
                    }
                });
                ttlGroup.addView(chip, wrapWrap());
            }
        };
        renderTtl[0].run();
        parent.addView(ttlCard, ttlCardLp);

        // 4. Danger Zone Card
        LinearLayout dangerCard = createCard(activity, p);
        LinearLayout.LayoutParams dgLp = matchWrap();
        dgLp.topMargin = dp(activity, 12);
        int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;

        dangerCard.addView(buildActionRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.ClearDeletedMessages), p.textPrimary, () -> {
                    if (ioBusy.get()) return;
                    new UiDialog.Builder(activity)
                            .setTitle(Translator.get(Keys.ClearDeletedMessages))
                            .setMessage(Translator.get(Keys.ClearDeletedConfirm))
                            .setPositiveButton(Translator.get(Keys.ClearAction), () -> {
                                if (ioBusy.get()) return;
                                MessageStorage.clearAllDeletedMessages(
                                        MessagesStorage.getInstance(account), count -> {
                                            if (dismissed.get()) return;
                                            String msg = count > 0
                                                    ? String.format(Locale.getDefault(), Translator.get(Keys.ClearedDeletedCount), count)
                                                    : Translator.get(Keys.NoDeletedMessages);
                                            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                                            onVaultMutated.run();
                                        });
                            })
                            .setNegativeButton(Translator.get(Keys.Cancel), null)
                            .show();
                }));
        dangerCard.addView(CreditsSheet.createDivider(activity, p));

        dangerCard.addView(buildActionRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.VaultClearEdited), p.textPrimary, () -> {
                    if (ioBusy.get()) return;
                    new UiDialog.Builder(activity)
                            .setTitle(Translator.get(Keys.VaultClearEdited))
                            .setMessage(Translator.get(Keys.VaultClearEditedConfirm))
                            .setPositiveButton(Translator.get(Keys.ClearAction), () -> {
                                if (ioBusy.get()) return;
                                MessageStorage.getStorage().post(() -> {
                                    VaultDatabase db = VaultDatabase.getInstance();
                                    int removed = db != null ? db.clearEditedForAccount(account) : 0;
                                    mainHandler.post(() -> {
                                        if (dismissed.get()) return;
                                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                                String.format(Locale.getDefault(), Translator.get(Keys.VaultClearedCount), removed));
                                        onVaultMutated.run();
                                    });
                                });
                            })
                            .setNegativeButton(Translator.get(Keys.Cancel), null)
                            .show();
                }));
        dangerCard.addView(CreditsSheet.createDivider(activity, p));

        dangerCard.addView(buildActionRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.VaultClearAll), dangerFg, () -> {
                    if (ioBusy.get()) return;
                    new UiDialog.Builder(activity)
                            .setTitle(Translator.get(Keys.VaultClearAll))
                            .setMessage(Translator.get(Keys.VaultClearAllConfirm))
                            .setPositiveButton(Translator.get(Keys.ClearAction), () -> {
                                if (ioBusy.get()) return;
                                MessageStorage.getStorage().post(() -> {
                                    VaultDatabase db = VaultDatabase.getInstance();
                                    int removed = db != null ? db.clearAllForAccount(account) : 0;
                                    mainHandler.post(() -> {
                                        if (dismissed.get()) return;
                                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                                String.format(Locale.getDefault(), Translator.get(Keys.VaultClearedCount), removed));
                                        onVaultMutated.run();
                                    });
                                });
                            })
                            .setNegativeButton(Translator.get(Keys.Cancel), null)
                            .show();
                }));
        parent.addView(dangerCard, dgLp);

        // Reload stats helper
        final Runnable reload = () -> MessageStorage.getStorage().post(() -> {
            VaultDatabase db = VaultDatabase.getInstance();
            final VaultModels.VaultStats st = db != null
                    ? db.getStats(account)
                    : new VaultModels.VaultStats(0, 0, 0, 0, 0, 0L, 0L);
            final VaultModels.AccountState accState = VaultAccountStateBridge.captureForAccount(account);
            mainHandler.post(() -> {
                if (dismissed.get() || activity.isFinishing()) return;
                delStatVal.setText(String.valueOf(st.deletedCount));
                String editSummary = st.editedVersionCount > 0
                        ? (st.editedMessageCount + " ("
                        + String.format(Locale.getDefault(), Translator.get(Keys.VaultEditCountBadge), st.editedVersionCount)
                        + ")")
                        : String.valueOf(st.editedMessageCount);
                editStatVal.setText(editSummary);
                accStateStatVal.setText(String.valueOf(accState.totalItemCount()));
                dbSizeVal.setText(formatSize(st.dbBytes));
                mediaSizeVal.setText(formatSize(st.mediaBytes));
                totalSizeVal.setText(formatSize(st.totalBytes()));
            });
        });
        reloadHolder[0] = reload;

        final Runnable syncIoButtons = () -> {
            boolean busy = ioBusy.get();
            exportBtn.setEnabled(!busy);
            importBtn.setEnabled(!busy);
            exportBtn.setAlpha(busy ? 0.55f : 1f);
            importBtn.setAlpha(busy ? 0.55f : 1f);
        };

        // Wire Export Vault (.zip)
        exportBtn.setOnClickListener(v -> {
            final boolean incDel = includeDeleted[0];
            final boolean incEdit = includeEdited[0];
            final boolean incMedia = includeMedia[0] && incDel;
            final boolean incAccState = includeAccountState[0];
            if (!incDel && !incEdit && !incAccState) {
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, Translator.get(Keys.VaultExportEmpty));
                return;
            }
            if (!ioBusy.compareAndSet(false, true)) return;
            syncIoButtons.run();
            MessageStorage.getStorage().post(() -> {
                try {
                    VaultDatabase db = VaultDatabase.getInstance();
                    List<VaultModels.DeletedEntry> deletedList = (db != null && incDel)
                            ? db.listDeletedEntriesWithRawData(account, 0L, MAX_EXPORT_RECORDS)
                            : Collections.emptyList();
                    List<VaultModels.EditedRecord> editedList = (db != null && incEdit)
                            ? db.listAllEditRecords(account, 0L, MAX_EXPORT_RECORDS)
                            : Collections.emptyList();
                    VaultModels.AccountState accState = incAccState
                            ? VaultAccountStateBridge.captureForAccount(account)
                            : VaultModels.AccountState.empty();

                    if (deletedList.isEmpty() && editedList.isEmpty() && accState.isEmpty()) {
                        mainHandler.post(() -> {
                            ioBusy.set(false);
                            syncIoButtons.run();
                            if (!dismissed.get()) {
                                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                        Translator.get(Keys.VaultExportEmpty));
                            }
                        });
                        return;
                    }

                    VaultAccountStateBridge.OwnerInfo owner = VaultAccountStateBridge.resolveOwnerInfo(account);
                    String fileName = "TeleVip_Vault_"
                            + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".zip";
                    ExportWriteOutcome outcome = writeVaultZipToDownloads(
                            activity, fileName, deletedList, editedList, incMedia,
                            accState, owner.userId, owner.displayLabel);

                    mainHandler.post(() -> {
                        ioBusy.set(false);
                        syncIoButtons.run();
                        if (dismissed.get()) return;
                        if (outcome != null && outcome.savedTarget != null) {
                            StringBuilder sb = new StringBuilder();
                            sb.append(String.format(Locale.getDefault(),
                                    Translator.get(Keys.VaultExportSuccess),
                                    outcome.result.deletedCount,
                                    outcome.result.editedCount,
                                    outcome.savedTarget));
                            if (outcome.result.accountStateCount > 0) {
                                sb.append(" \u00B7 ").append(String.format(Locale.getDefault(),
                                        Translator.get(Keys.VaultAccountStateCount),
                                        outcome.result.accountStateCount));
                            }
                            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, sb.toString());
                        } else {
                            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                    Translator.get(Keys.DeletedExportFailed));
                        }
                    });
                } catch (Throwable t) {
                    Logger.e(t);
                    mainHandler.post(() -> {
                        ioBusy.set(false);
                        syncIoButtons.run();
                        if (!dismissed.get()) {
                            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                    Translator.get(Keys.DeletedExportFailed));
                        }
                    });
                }
            });
        });

        // Wire Import Vault (.zip or .json via shared UiFilePicker)
        importBtn.setOnClickListener(v -> {
            if (ioBusy.get()) return;
            UiFilePicker.openDocument(
                    activity,
                    "*/*",
                    null,
                    uri -> {
                        if (!ioBusy.compareAndSet(false, true)) return;
                        syncIoButtons.run();
                        importVaultFromUri(
                                activity, uri, account, mainHandler, dismissed,
                                toastView, hideToastHolder, () -> {
                                    ioBusy.set(false);
                                    syncIoButtons.run();
                                }, onVaultMutated);
                    });
        });

        reload.run();
    }

    private static final class ExportWriteOutcome {
        final String savedTarget;
        final VaultBackupCodec.ExportResult result;

        ExportWriteOutcome(String savedTarget, VaultBackupCodec.ExportResult result) {
            this.savedTarget = savedTarget;
            this.result = result;
        }
    }

    private static ExportWriteOutcome writeVaultZipToDownloads(
            Context ctx,
            String fileName,
            List<VaultModels.DeletedEntry> deletedList,
            List<VaultModels.EditedRecord> editedList,
            boolean includeMedia,
            VaultModels.AccountState accountState,
            long ownerUserId,
            String ownerLabel) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                ContentResolver cr = ctx.getContentResolver();
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    boolean wrote = false;
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os != null) {
                            VaultBackupCodec.ExportResult res = VaultBackupCodec.exportToZip(
                                    os, deletedList, editedList, includeMedia,
                                    accountState, ownerUserId, ownerLabel);
                            wrote = true;
                            ContentValues done = new ContentValues();
                            done.put(MediaStore.Downloads.IS_PENDING, 0);
                            try { cr.update(uri, done, null, null); } catch (Throwable ignored) {}
                            return new ExportWriteOutcome("Downloads/" + fileName, res);
                        }
                    } finally {
                        if (!wrote) {
                            try { cr.delete(uri, null, null); } catch (Throwable ignored) {}
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        try {
            File baseDir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (baseDir == null) baseDir = ctx.getExternalFilesDir(null);
            if (baseDir == null) return null;
            if (!baseDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                baseDir.mkdirs();
            }
            File outFile = new File(baseDir, fileName);
            VaultBackupCodec.ExportResult res;
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                res = VaultBackupCodec.exportToZip(
                        fos, deletedList, editedList, includeMedia,
                        accountState, ownerUserId, ownerLabel);
            }
            return new ExportWriteOutcome("Downloads/" + outFile.getName(), res);
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static void importVaultFromUri(
            final Activity activity,
            final Uri uri,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onDone,
            final Runnable onImported) {
        if (uri == null) {
            if (onDone != null) mainHandler.post(onDone);
            return;
        }
        MessageStorage.getStorage().post(() -> {
            boolean handedOff = false;
            try {
                VaultBackupCodec.BackupSummary summary = null;
                try (InputStream is = activity.getContentResolver().openInputStream(uri)) {
                    if (is != null) {
                        summary = VaultBackupCodec.inspectFromStream(is);
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }

                if (summary == null || !summary.validFormat || summary.totalEntries() == 0) {
                    String errMsg = (summary != null && summary.isSettingsBackup)
                            ? Translator.get(Keys.VaultImportWrongSettingsFile)
                            : Translator.get(Keys.DeletedImportFailed);
                    handedOff = true;
                    postFeedback(activity, mainHandler, dismissed, toastView, hideToastHolder, errMsg, onDone, null);
                    return;
                }

                VaultAccountStateBridge.OwnerInfo currentOwner = VaultAccountStateBridge.resolveOwnerInfo(account);
                if (summary.ownerUserId > 0L
                        && currentOwner.userId > 0L
                        && summary.ownerUserId != currentOwner.userId) {
                    final String backupOwnerStr = !summary.ownerLabel.isEmpty()
                            ? (summary.ownerLabel + " (ID " + summary.ownerUserId + ")")
                            : ("ID " + summary.ownerUserId);
                    final String currentOwnerStr = currentOwner.formattedSummary();
                    handedOff = true;
                    mainHandler.post(() -> {
                        if (dismissed.get() || activity.isFinishing()) {
                            if (onDone != null) onDone.run();
                            return;
                        }
                        final AtomicBoolean confirmed = new AtomicBoolean(false);
                        android.app.Dialog dlg = new UiDialog.Builder(activity)
                                .setTitle(Translator.get(Keys.VaultAccountMismatchTitle))
                                .setMessage(String.format(Locale.getDefault(),
                                        Translator.get(Keys.VaultAccountMismatchMsg),
                                        backupOwnerStr, currentOwnerStr))
                                .setPositiveButton(Translator.get(Keys.VaultImportAnyway), () -> {
                                    confirmed.set(true);
                                    MessageStorage.getStorage().post(() -> executeVaultImport(
                                            activity, uri, account, mainHandler, dismissed,
                                            toastView, hideToastHolder, onDone, onImported));
                                })
                                .setNegativeButton(Translator.get(Keys.Cancel), null)
                                .show();
                        if (dlg != null) {
                            dlg.setOnDismissListener(d -> mainHandler.post(() -> {
                                if (!confirmed.get() && onDone != null) onDone.run();
                            }));
                        } else if (onDone != null) {
                            onDone.run();
                        }
                    });
                    return;
                }

                handedOff = true;
                executeVaultImport(
                        activity, uri, account, mainHandler, dismissed,
                        toastView, hideToastHolder, onDone, onImported);
            } catch (Throwable t) {
                Logger.e(t);
                if (!handedOff) {
                    postFeedback(activity, mainHandler, dismissed, toastView, hideToastHolder,
                            Translator.get(Keys.DeletedImportFailed), onDone, null);
                }
            }
        });
    }

    private static void executeVaultImport(
            final Activity activity,
            final Uri uri,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onDone,
            final Runnable onImported) {
        boolean notified = false;
        try {
            VaultBackupCodec.ImportBundle bundle = null;
            try (InputStream is = activity.getContentResolver().openInputStream(uri)) {
                if (is != null) {
                    bundle = VaultBackupCodec.importFromStream(is, account, VaultMediaStore.getMediaDir());
                }
            } catch (Throwable t) {
                Logger.e(t);
            }

            if (bundle == null || !bundle.validFormat || bundle.totalEntries() == 0) {
                notified = true;
                postFeedback(activity, mainHandler, dismissed, toastView, hideToastHolder,
                        Translator.get(Keys.DeletedImportFailed), onDone, null);
                return;
            }

            VaultDatabase db = VaultDatabase.getInstance();
            int delSaved = db != null ? db.saveDeletedEntriesBatchSync(bundle.deletedEntries) : 0;
            int editSaved = db != null ? db.saveImportedEditRecordsBatchSync(bundle.editedRecords) : 0;

            VaultAccountStateBridge.ApplyOutcome accOutcome =
                    VaultAccountStateBridge.applyForAccount(account, bundle.accountState);

            StringBuilder msgSb = new StringBuilder();
            msgSb.append(String.format(Locale.getDefault(),
                    Translator.get(Keys.VaultImportSuccess),
                    delSaved, editSaved, bundle.mediaRestoredCount));
            if (accOutcome.itemsApplied > 0) {
                msgSb.append(" \u00B7 ").append(String.format(Locale.getDefault(),
                        Translator.get(Keys.VaultAccountStateCount), accOutcome.itemsApplied));
            }

            final String finalMsg = msgSb.toString();
            final boolean suggestRestart = accOutcome.needsRestart;
            notified = true;
            mainHandler.post(() -> {
                if (onDone != null) onDone.run();
                if (!dismissed.get()) {
                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, finalMsg);
                    if (onImported != null) onImported.run();
                } else if (!activity.isFinishing()) {
                    Toast.makeText(activity, finalMsg, Toast.LENGTH_SHORT).show();
                }
                if (suggestRestart && !activity.isFinishing()) {
                    new UiDialog.Builder(activity)
                            .setTitle(Translator.get(Keys.RestartRequired))
                            .setMessage(Translator.get(Keys.RestartRequiredPromptMessage))
                            .setPositiveButton(Translator.get(Keys.RestartApp),
                                    () -> RestartTrampolineActivity.restartHost(activity))
                            .setNegativeButton(Translator.get(Keys.RestartLater), null)
                            .show();
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
            if (!notified) {
                postFeedback(activity, mainHandler, dismissed, toastView, hideToastHolder,
                        Translator.get(Keys.DeletedImportFailed), onDone, null);
            }
        }
    }

    private static void postFeedback(
            final Activity activity,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final String msg,
            final Runnable onDone,
            final Runnable onSuccess) {
        mainHandler.post(() -> {
            if (onDone != null) onDone.run();
            if (!dismissed.get()) {
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                if (onSuccess != null) onSuccess.run();
            } else if (!activity.isFinishing()) {
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    // =========================================================================
    // UI COMPONENT HELPERS
    // =========================================================================

    private interface BoolConsumer {
        void accept(boolean value);
    }

    private static TextView addStatRow(
            Activity activity,
            LinearLayout card,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String label,
            String initialValue) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rLp = matchWrap();
        rLp.topMargin = dp(activity, 8);

        TextView lblTv = new TextView(activity);
        lblTv.setText(label);
        lblTv.setTextColor(p.textSecondary);
        lblTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        lblTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        lblTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        row.addView(lblTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valTv = new TextView(activity);
        valTv.setText(initialValue);
        valTv.setTextColor(p.textPrimary);
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        valTv.setTypeface(mediumTf);
        row.addView(valTv, wrapWrap());

        card.addView(row, rLp);
        return valTv;
    }

    private static View buildSwitchRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String title,
            String subtitle,
            boolean initialValue,
            BoolConsumer onToggle) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(activity, 16), dp(activity, 11), dp(activity, 16), dp(activity, 11));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tTv.setTypeface(mediumTf);
        tTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(tTv, matchWrap());

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sTv = new TextView(activity);
            sTv.setText(subtitle);
            sTv.setTextColor(p.textSecondary);
            sTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            sTv.setLineSpacing(dp(activity, 1.5f), 1f);
            sTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            sTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams sLp = matchWrap();
            sLp.topMargin = dp(activity, 2);
            textCol.addView(sTv, sLp);
        }

        final boolean[] state = {initialValue};
        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, initialValue, p);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
        if (rtl) {
            swLp.rightMargin = dp(activity, 12);
            row.addView(sw, swLp);
            row.addView(textCol, tLp);
        } else {
            tLp.rightMargin = dp(activity, 12);
            row.addView(textCol, tLp);
            row.addView(sw, swLp);
        }

        row.setOnClickListener(v -> {
            state[0] = !state[0];
            sw.setChecked(state[0], true);
            onToggle.accept(state[0]);
        });
        return row;
    }

    private static View buildActionRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String title,
            int textColor,
            Runnable onClick) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 48));
        row.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        TextView tv = new TextView(activity);
        tv.setText(title);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tv.setTypeface(mediumTf);
        tv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        row.addView(tv, matchWrap());
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private static View buildEmptyCard(
            Activity activity, UiDesign.Palette p, Typeface mediumTf, String titleText, String hintText) {
        LinearLayout card = createCard(activity, p);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(activity, 20), dp(activity, 28), dp(activity, 20), dp(activity, 28));

        TextView title = new TextView(activity);
        title.setText(titleText);
        title.setTextColor(p.textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        title.setTypeface(mediumTf);
        title.setGravity(Gravity.CENTER);
        card.addView(title, matchWrap());

        TextView hint = new TextView(activity);
        hint.setText(hintText);
        hint.setTextColor(p.textSecondary);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(activity, 2f), 1f);
        LinearLayout.LayoutParams hLp = matchWrap();
        hLp.topMargin = dp(activity, 6);
        card.addView(hint, hLp);
        return card;
    }

    private static TextView createBadgePill(
            Activity activity, Typeface mediumTf, String text, int fgColor, int bgColor) {
        TextView pill = new TextView(activity);
        pill.setText(text);
        pill.setTextColor(fgColor);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        pill.setTypeface(mediumTf);
        pill.setSingleLine(true);
        pill.setPadding(dp(activity, 7), dp(activity, 2), dp(activity, 7), dp(activity, 2));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(activity, 8));
        pill.setBackground(bg);
        return pill;
    }

    private static void addFilterChip(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            LinearLayout row,
            String text,
            boolean selected,
            Runnable onClick) {
        TextView chip = createSelectableChip(activity, p, mediumTf, text, selected);
        chip.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = wrapWrap();
        lp.setMarginEnd(dp(activity, 8));
        row.addView(chip, lp);
    }

    private static TextView createSelectableChip(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String text,
            boolean selected) {
        TextView chip = new TextView(activity);
        chip.setText(text);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        chip.setTypeface(mediumTf);
        chip.setSingleLine(true);
        chip.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(activity, 14));
        if (selected) {
            bg.setColor(p.accentBlue);
            chip.setTextColor(Color.WHITE);
        } else {
            bg.setColor(p.nativeMutedPillBg);
            bg.setStroke(Math.max(1, dp(activity, 0.75f)), p.divider);
            chip.setTextColor(p.textPrimary);
        }
        chip.setBackground(bg);
        chip.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 14)));
        UiDesign.attachPressScale(chip);
        return chip;
    }

    private static TextView createMiniActionPill(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String text,
            int textColor,
            int bgColor) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btn.setTypeface(mediumTf);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(activity, 10), dp(activity, 6), dp(activity, 10), dp(activity, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(activity, 12));
        btn.setBackground(bg);
        btn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 12)));
        UiDesign.attachPressScale(btn);
        return btn;
    }

    private static TextView createTextAction(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String text,
            int color) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(mediumTf);
        tv.setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 4));
        tv.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 8)));
        return tv;
    }

    private static TextView createSectionCaption(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(mediumTf);
        tv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        return tv;
    }

    private static LinearLayout createCard(Activity activity, UiDesign.Palette p) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(activity, p.cardRadiusDp)));
        card.setClipToPadding(false);
        return card;
    }

    private static String trimChipTitle(String title, long dialogId) {
        String label = (title != null && !title.isEmpty()) ? title : ("ID " + dialogId);
        return label.length() > 20 ? (label.substring(0, 19) + "\u2026") : label;
    }

    private static void copyToClipboard(Context ctx, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Vault", text));
            }
        } catch (Throwable ignored) {}
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
