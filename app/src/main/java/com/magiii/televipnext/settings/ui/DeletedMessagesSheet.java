package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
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
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigItem;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.Database.DeletedMediaVault;
import com.magiii.televipnext.Database.DeletedMessageDatabase;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.features.filters.MessageSnapshotExtractor;
import com.magiii.televipnext.features.messages.DeletedBadgeRenderer;
import com.magiii.televipnext.features.messages.DeletedMessageDetailsSheet;
import com.magiii.televipnext.features.messages.DeletedMessagesConfig;
import com.magiii.televipnext.features.messages.MessageTimeModifier;
import com.magiii.televipnext.features.messages.ShowDeletedMessages;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.settings.NativeFeatureNavigator;
import com.magiii.televipnext.settings.ui.FilterKeywordChips.WrapChipGroup;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.ui.ChatActivity;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Unified 2-tab bottom sheet for the Deleted Messages suite:
 * <ul>
 *     <li><b>Settings</b>: master &amp; scope switches (Private/Groups/Channels), live bubble preview
 *     with composable vector badge components &amp; color swatches, Vault toggle, ignore bots,
 *     TTL auto-cleanup, excluded chats picker, and clear actions.</li>
 *     <li><b>Vault</b>: independent WAL SQLite browser, live search, per-dialog filter chips,
 *     per-chat clear, JSON backup export/import, and {@code messages_v2} restoration.</li>
 * </ul>
 */
public final class DeletedMessagesSheet {

    private static final int DANGER_LIGHT = 0xFFD93025;
    private static final int DANGER_DARK = 0xFFFF6B6B;
    private static final int DANGER_BG_LIGHT = 0x1AD93025;
    private static final int DANGER_BG_DARK = 0x26FF6B6B;
    private static final int PAGE_SIZE = 40;
    private static final int REQ_IMPORT_JSON = 0x7456;
    private static final int MAX_IMPORT_JSON_BYTES = 16 * 1024 * 1024;

    private interface UriPickCallback {
        void onUriSelected(Uri uri);
    }

    private static final Set<Method> HOOKED_ACTIVITY_RESULT_METHODS =
            Collections.synchronizedSet(new HashSet<>());
    private static volatile UriPickCallback pendingUriCallback;

    private DeletedMessagesSheet() {}

    public static void show(Context ctx, UiDesign.Palette palette, Runnable onChanged) {
        showInternal(ctx, palette, false, 0L, null, null, onChanged);
    }

    /**
     * Opens the Deleted Messages sheet directly on the Vault tab pre-filtered to {@code dialogId},
     * invoked from {@code ChatActivity}'s 3-dot overflow menu.
     */
    public static void showForChat(Context ctx, long dialogId, String chatTitle, Object activeChatActivity) {
        showInternal(ctx, null, true, dialogId, chatTitle, activeChatActivity, null);
    }

    private static void showInternal(
            Context ctx,
            UiDesign.Palette palette,
            final boolean openOnVault,
            final long initialDialogId,
            final String initialChatTitle,
            final Object activeChatActivity,
            Runnable onChanged) {
        final Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        try {
            final UiDesign.Palette p = palette != null ? palette : UiDesign.Palette.of(Theme.isLight());
            final Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            final boolean rtl = Translator.isRtl();
            final int account = UserConfig.getSelectedAccount();
            final Handler mainHandler = new Handler(Looper.getMainLooper());
            final Runnable[] hideToastHolder = new Runnable[1];
            final Runnable[] pendingSearchHolder = new Runnable[1];
            final AtomicBoolean dismissed = new AtomicBoolean(false);
            final String headerSub = (openOnVault && initialChatTitle != null && !initialChatTitle.isEmpty())
                    ? initialChatTitle : null;

            final UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.ShowDeletedMessages), headerSub, 0.92f, 780);
            sheet.enableKeyboardInsets();
            final TextView toastView = sheet.attachToastOverlay();
            final LinearLayout content = sheet.content;

            // Pinned 2-tab bar: Settings (default from Settings) | Vault (default from Chat menu)
            final UiDesign.SegmentedTabBar tabBar = new UiDesign.SegmentedTabBar(
                    activity,
                    new String[]{Translator.get(Keys.DeletedTabSettings), Translator.get(Keys.DeletedTabArchive)},
                    p,
                    openOnVault ? 1 : 0);
            LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 40));
            tabLp.setMargins(dp(activity, 14), 0, dp(activity, 14), dp(activity, 10));
            sheet.addPinnedHeader(tabBar, tabLp);

            final LinearLayout settingsContainer = new LinearLayout(activity);
            settingsContainer.setOrientation(LinearLayout.VERTICAL);
            settingsContainer.setVisibility(openOnVault ? View.GONE : View.VISIBLE);
            final LinearLayout archiveContainer = new LinearLayout(activity);
            archiveContainer.setOrientation(LinearLayout.VERTICAL);
            archiveContainer.setVisibility(openOnVault ? View.VISIBLE : View.GONE);

            content.addView(settingsContainer, matchWrap());
            content.addView(archiveContainer, matchWrap());

            final Runnable[] reloadArchiveHolder = new Runnable[1];
            final Runnable notifyChanged = () -> {
                if (onChanged != null) onChanged.run();
            };

            buildSettingsTab(
                    activity, sheet, tabBar, p, mediumTf, rtl, account, mainHandler, dismissed,
                    toastView, hideToastHolder,
                    settingsContainer, () -> {
                        if (reloadArchiveHolder[0] != null) reloadArchiveHolder[0].run();
                        notifyChanged.run();
                    });

            buildVaultTab(
                    activity, sheet, p, mediumTf, rtl, account, mainHandler, dismissed,
                    toastView, hideToastHolder, pendingSearchHolder,
                    initialDialogId, initialChatTitle, activeChatActivity,
                    archiveContainer, reloadArchiveHolder, notifyChanged);

            tabBar.setOnTabSelectedListener(index -> {
                settingsContainer.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
                archiveContainer.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
                if (index == 1 && reloadArchiveHolder[0] != null) {
                    reloadArchiveHolder[0].run();
                }
            });

            sheet.dialog.setOnDismissListener(d -> {
                dismissed.set(true);
                pendingUriCallback = null;
                if (pendingSearchHolder[0] != null) {
                    mainHandler.removeCallbacks(pendingSearchHolder[0]);
                    pendingSearchHolder[0] = null;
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
    // TAB 1: VAULT BROWSER
    // =========================================================================

    private static void buildVaultTab(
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
            final Runnable onChanged) {

        final long[] selectedDialogId = {initialDialogId};
        final String[] searchQuery = {""};
        final int[] currentLimit = {PAGE_SIZE};
        final AtomicInteger reloadGen = new AtomicInteger(0);

        // 1. Stats + Actions Card
        LinearLayout headerCard = createCard(activity, p);
        headerCard.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));

        final TextView statsTv = new TextView(activity);
        statsTv.setTextColor(p.textSecondary);
        statsTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statsTv.setTypeface(mediumTf);
        statsTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        statsTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        statsTv.setText(String.format(Locale.getDefault(), Translator.get(Keys.DeletedStatsFormat), 0, 0, "0 KB"));
        headerCard.addView(statsTv, matchWrap());

        LinearLayout actionRow = new LinearLayout(activity);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        LinearLayout.LayoutParams actLp = matchWrap();
        actLp.topMargin = dp(activity, 10);

        TextView exportBtn = createMiniActionPill(activity, p, mediumTf, Translator.get(Keys.DeletedExportJson), p.accentBlue, p.accentSoft);
        TextView importBtn = createMiniActionPill(activity, p, mediumTf, Translator.get(Keys.DeletedImportJson), p.textPrimary, p.nativeMutedPillBg);
        TextView restoreBtn = createMiniActionPill(activity, p, mediumTf, Translator.get(Keys.DeletedRestoreChat), p.nativeChipOnText, p.nativeChipOnBg);

        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(activity, 34), 1f);
        b1Lp.setMarginEnd(dp(activity, 6));
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(0, dp(activity, 34), 1f);
        b2Lp.setMarginEnd(dp(activity, 6));
        LinearLayout.LayoutParams b3Lp = new LinearLayout.LayoutParams(0, dp(activity, 34), 1f);

        actionRow.addView(exportBtn, b1Lp);
        actionRow.addView(importBtn, b2Lp);
        actionRow.addView(restoreBtn, b3Lp);
        headerCard.addView(actionRow, actLp);
        parent.addView(headerCard, matchWrap());

        // 2. Search Bar
        EditText searchEt = UiDialog.createEditText(activity, Translator.get(Keys.DeletedSearchHint), InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams searchLp = matchWrap();
        searchLp.topMargin = dp(activity, 10);
        parent.addView(searchEt, searchLp);

        // 3. Dialog Filter Chips Strip
        HorizontalScrollView chipsScroll = new HorizontalScrollView(activity);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout chipsRow = new LinearLayout(activity);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        chipsScroll.addView(chipsRow, wrapWrap());
        LinearLayout.LayoutParams chipsLp = matchWrap();
        chipsLp.topMargin = dp(activity, 10);
        parent.addView(chipsScroll, chipsLp);

        // 4. Contextual "Clear This Chat" row (visible only when a dialog chip is selected)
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

        // 5. Entries List Container
        final LinearLayout listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = matchWrap();
        listLp.topMargin = dp(activity, 10);
        parent.addView(listContainer, listLp);

        final Runnable reload = () -> {
            final int myGen = reloadGen.incrementAndGet();
            MessageStorage.getStorage().post(() -> {
            if (myGen != reloadGen.get()) return;
            DeletedMessageDatabase db = DeletedMessageDatabase.getInstance();
            final DeletedMessageDatabase.ArchiveStats stats = db != null
                    ? db.getStats(account)
                    : new DeletedMessageDatabase.ArchiveStats(0, 0, 0L);
            final List<DeletedMessageDatabase.DialogSummary> dialogs = db != null
                    ? db.listDialogsWithCounts(account)
                    : new ArrayList<>();
            final List<DeletedMessageDatabase.DeletedEntry> entries = db != null
                    ? db.listEntries(account, selectedDialogId[0], searchQuery[0], currentLimit[0], 0)
                    : new ArrayList<>();

            mainHandler.post(() -> {
                if (dismissed.get() || activity.isFinishing() || myGen != reloadGen.get()) return;
                statsTv.setText(String.format(Locale.getDefault(),
                        Translator.get(Keys.DeletedStatsFormat),
                        stats.totalMessages,
                        stats.dialogCount,
                        formatSize(stats.dbSizeBytes)));

                // Render dialog filter chips
                chipsRow.removeAllViews();
                addFilterChip(activity, p, mediumTf, chipsRow,
                        Translator.get(Keys.DeletedFilterAll) + " (" + stats.totalMessages + ")",
                        selectedDialogId[0] == 0L,
                        () -> {
                            selectedDialogId[0] = 0L;
                            currentLimit[0] = PAGE_SIZE;
                            if (reloadHolder[0] != null) reloadHolder[0].run();
                        });

                boolean selectedStillPresent = (selectedDialogId[0] == 0L);
                for (DeletedMessageDatabase.DialogSummary ds : dialogs) {
                    if (ds.dialogId == selectedDialogId[0]) selectedStillPresent = true;
                    String label = !ds.dialogTitle.isEmpty() ? ds.dialogTitle : ("ID " + ds.dialogId);
                    if (label.length() > 20) label = label.substring(0, 19) + "\u2026";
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
                        String curLabel = (initialChatTitle != null && !initialChatTitle.isEmpty())
                                ? initialChatTitle : ("ID " + initialDialogId);
                        if (curLabel.length() > 20) curLabel = curLabel.substring(0, 19) + "\u2026";
                        addFilterChip(activity, p, mediumTf, chipsRow,
                                curLabel + " (0)", true, () -> {});
                    } else {
                        selectedDialogId[0] = 0L;
                        if (reloadHolder[0] != null) {
                            reloadHolder[0].run();
                            return;
                        }
                    }
                }
                chatClearBar.setVisibility(selectedDialogId[0] != 0L && selectedStillPresent ? View.VISIBLE : View.GONE);

                // Render entries
                listContainer.removeAllViews();
                if (entries.isEmpty()) {
                    listContainer.addView(buildEmptyArchiveCard(activity, p, mediumTf), matchWrap());
                } else {
                    SimpleDateFormat timeFmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
                    int badgeColor = DeletedMessagesConfig.resolveActiveBadgeColor();
                    for (int i = 0; i < entries.size(); i++) {
                        View card = buildEntryCard(
                                activity, sheet, p, mediumTf, rtl, entries.get(i), timeFmt, badgeColor,
                                activeChatActivity, mainHandler, dismissed, reloadGen, myGen, toastView, hideToastHolder, () -> {
                                    if (reloadHolder[0] != null) reloadHolder[0].run();
                                    onChanged.run();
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

        // Wire search box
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

        // Wire Clear This Chat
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
                                        onChanged.run();
                                    }))
                    .setNegativeButton(Translator.get(Keys.Cancel), null)
                    .show();
        });

        // Wire Export JSON
        exportBtn.setOnClickListener(v -> MessageStorage.getStorage().post(() -> {
            try {
                DeletedMessageDatabase db = DeletedMessageDatabase.getInstance();
                List<DeletedMessageDatabase.DeletedEntry> all = db != null
                        ? db.listEntriesWithRawData(account, selectedDialogId[0], 5000)
                        : new ArrayList<>();
                if (all.isEmpty()) {
                    mainHandler.post(() -> {
                        if (dismissed.get()) return;
                        UiBottomSheet.showToast(
                                toastView, mainHandler, hideToastHolder, Translator.get(Keys.NoDeletedMessages));
                    });
                    return;
                }
                String json = DeletedMessageDatabase.exportEntriesToJson(all);
                String fileName = "TeleVip_Deleted_"
                        + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".json";
                String savedTarget = writeJsonToDownloadsOrInternal(activity, fileName, json);
                final int count = all.size();
                mainHandler.post(() -> {
                    if (dismissed.get()) return;
                    if (savedTarget != null) {
                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                String.format(Locale.getDefault(), Translator.get(Keys.DeletedExportSuccess), count, savedTarget));
                    } else {
                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                Translator.get(Keys.DeletedExportFailed));
                    }
                });
            } catch (Throwable t) {
                Logger.e(t);
                mainHandler.post(() -> {
                    if (dismissed.get()) return;
                    UiBottomSheet.showToast(
                            toastView, mainHandler, hideToastHolder, Translator.get(Keys.DeletedExportFailed));
                });
            }
        }));

        // Wire Import JSON
        importBtn.setOnClickListener(v -> showImportJsonDialog(
                activity, p, mediumTf, account, mainHandler, dismissed, toastView, hideToastHolder, () -> {
                    reload.run();
                    onChanged.run();
                }));

        // Wire Restore to Chat DB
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

    private static View buildEmptyArchiveCard(Activity activity, UiDesign.Palette p, Typeface mediumTf) {
        LinearLayout card = createCard(activity, p);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(activity, 20), dp(activity, 28), dp(activity, 20), dp(activity, 28));

        TextView title = new TextView(activity);
        title.setText(Translator.get(Keys.DeletedArchiveEmpty));
        title.setTextColor(p.textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        title.setTypeface(mediumTf);
        title.setGravity(Gravity.CENTER);
        card.addView(title, matchWrap());

        TextView hint = new TextView(activity);
        hint.setText(Translator.get(Keys.DeletedArchiveEmptyHint));
        hint.setTextColor(p.textSecondary);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(activity, 2f), 1f);
        LinearLayout.LayoutParams hLp = matchWrap();
        hLp.topMargin = dp(activity, 6);
        card.addView(hint, hLp);
        return card;
    }

    private static View buildEntryCard(
            final Activity activity,
            final UiBottomSheet sheet,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final DeletedMessageDatabase.DeletedEntry entry,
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

        // Top row: Chat Title + Deleted Timestamp pill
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
        TextView timePill = new TextView(activity);
        timePill.setText(timeText);
        timePill.setTextColor(badgeColor);
        timePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        timePill.setTypeface(mediumTf);
        timePill.setSingleLine(true);
        timePill.setPadding(dp(activity, 7), dp(activity, 2), dp(activity, 7), dp(activity, 2));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor((badgeColor & 0x00FFFFFF) | 0x22000000);
        pillBg.setCornerRadius(dp(activity, 8));
        timePill.setBackground(pillBg);
        topRow.addView(timePill, wrapWrap());
        card.addView(topRow, matchWrap());

        // Sub row: Sender + #msgId + Media summary + Saved Media badge
        boolean hasSavedMedia = DeletedMediaVault.hasSavedFile(entry.mediaPath);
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
            TextView mediaPill = new TextView(activity);
            mediaPill.setText(Translator.get(Keys.DeletedMediaSaved));
            mediaPill.setTextColor(p.accentBlue);
            mediaPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            mediaPill.setTypeface(mediumTf);
            mediaPill.setSingleLine(true);
            mediaPill.setPadding(dp(activity, 6), dp(activity, 1.5f), dp(activity, 6), dp(activity, 1.5f));
            GradientDrawable mpBg = new GradientDrawable();
            mpBg.setColor(p.accentSoft);
            mpBg.setCornerRadius(dp(activity, 7));
            mediaPill.setBackground(mpBg);
            LinearLayout.LayoutParams mpLp = wrapWrap();
            mpLp.setMarginStart(dp(activity, 6));
            subRow.addView(mediaPill, mpLp);
        }
        card.addView(subRow, subLp);

        // Message text preview (+ optional mini image thumbnail when saved image exists)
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

        if (hasSavedMedia && DeletedMediaVault.isImageFile(entry.mediaPath)) {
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
                final Bitmap bmp = DeletedMediaVault.decodeSampledBitmap(imgPath, 128);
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
    // TAB 0: SETTINGS & APPEARANCE
    // =========================================================================

    private static void buildSettingsTab(
            final Activity activity,
            final UiBottomSheet sheet,
            final View tabBar,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final LinearLayout parent,
            final Runnable onDataChanged) {

        // 0. Master & Scope Controls Card (Private Chats / Groups / Channels)
        LinearLayout scopeCard = createCard(activity, p);
        final ConfigItem[] scopeItems = {
                ConfigManager.showDeletedPrivate,
                ConfigManager.showDeletedGroups,
                ConfigManager.showDeletedChannels
        };
        final String[] scopeKeys = {
                Keys.ShowDeletedPrivate,
                Keys.ShowDeletedGroups,
                Keys.ShowDeletedChannels
        };
        final UiDesign.PillSwitchView[] scopeSwitches = new UiDesign.PillSwitchView[3];
        final UiDesign.PillSwitchView[] masterSwitchHolder = new UiDesign.PillSwitchView[1];

        final Runnable syncScopeStates = () -> {
            boolean anyOn = false;
            for (int i = 0; i < scopeItems.length; i++) {
                boolean enabled = scopeItems[i] != null && scopeItems[i].isEnable();
                if (enabled) anyOn = true;
                if (scopeSwitches[i] != null) scopeSwitches[i].setChecked(enabled, true);
            }
            if (masterSwitchHolder[0] != null) masterSwitchHolder[0].setChecked(anyOn, true);
            if (ConfigManager.showDeletedMessages != null) {
                ConfigManager.showDeletedMessages.setEnable(anyOn);
            }
            if (anyOn) {
                ShowDeletedMessages.init();
            }
            onDataChanged.run();
        };

        // Master Toggle Row
        LinearLayout masterRow = new LinearLayout(activity);
        masterRow.setOrientation(LinearLayout.HORIZONTAL);
        masterRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        masterRow.setGravity(Gravity.CENTER_VERTICAL);
        masterRow.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
        masterRow.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout mTextCol = new LinearLayout(activity);
        mTextCol.setOrientation(LinearLayout.VERTICAL);
        TextView mTitle = new TextView(activity);
        mTitle.setText(Translator.get(Keys.ShowDeletedMessages));
        mTitle.setTextColor(p.textPrimary);
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        mTitle.setTypeface(mediumTf);
        mTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        mTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        mTextCol.addView(mTitle, matchWrap());

        String mDescStr = Translator.getOrDefault(Keys.ShowDeletedMessages + "Desc", "");
        if (!TextUtils.isEmpty(mDescStr)) {
            TextView mSub = new TextView(activity);
            mSub.setText(mDescStr);
            mSub.setTextColor(p.textSecondary);
            mSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            mSub.setLineSpacing(dp(activity, 1.5f), 1f);
            mSub.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            mSub.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams msLp = matchWrap();
            msLp.topMargin = dp(activity, 2);
            mTextCol.addView(mSub, msLp);
        }

        UiDesign.PillSwitchView masterSw = new UiDesign.PillSwitchView(
                activity, ConfigManager.isShowDeletedAnyEnabled(), p);
        masterSwitchHolder[0] = masterSw;
        LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams mSwLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
        if (rtl) {
            mSwLp.rightMargin = dp(activity, 12);
            masterRow.addView(masterSw, mSwLp);
            masterRow.addView(mTextCol, mtLp);
        } else {
            mtLp.rightMargin = dp(activity, 12);
            masterRow.addView(mTextCol, mtLp);
            masterRow.addView(masterSw, mSwLp);
        }
        masterRow.setOnClickListener(v -> {
            boolean next = !ConfigManager.isShowDeletedAnyEnabled();
            for (int i = 0; i < scopeItems.length; i++) {
                // Turning master ON enables Private + Groups by default (Channels remains opt-in);
                // turning master OFF disables all 3 scopes cleanly.
                boolean val = next && (i != 2);
                ConfigPreferences.putBoolean(scopeKeys[i], val);
                if (scopeItems[i] != null) scopeItems[i].setEnable(val);
            }
            syncScopeStates.run();
        });
        scopeCard.addView(masterRow, matchWrap());

        for (int i = 0; i < scopeKeys.length; i++) {
            scopeCard.addView(CreditsSheet.createDivider(activity, p));
            final int idx = i;
            LinearLayout sRow = new LinearLayout(activity);
            sRow.setOrientation(LinearLayout.HORIZONTAL);
            sRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            sRow.setGravity(Gravity.CENTER_VERTICAL);
            sRow.setPadding(dp(activity, 20), dp(activity, 11), dp(activity, 16), dp(activity, 11));
            sRow.setBackground(UiDesign.createRowRipple(p.ripple));

            TextView sTitle = new TextView(activity);
            sTitle.setText(Translator.get(scopeKeys[idx]));
            sTitle.setTextColor(p.textPrimary);
            sTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            sTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            sTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

            boolean initOn = scopeItems[idx] != null && scopeItems[idx].isEnable();
            UiDesign.PillSwitchView sSw = new UiDesign.PillSwitchView(activity, initOn, p);
            scopeSwitches[idx] = sSw;

            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams sSwLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
            if (rtl) {
                sSwLp.rightMargin = dp(activity, 12);
                sRow.addView(sSw, sSwLp);
                sRow.addView(sTitle, stLp);
            } else {
                stLp.rightMargin = dp(activity, 12);
                sRow.addView(sTitle, stLp);
                sRow.addView(sSw, sSwLp);
            }
            sRow.setOnClickListener(v -> {
                boolean cur = scopeItems[idx] != null && scopeItems[idx].isEnable();
                boolean next = !cur;
                ConfigPreferences.putBoolean(scopeKeys[idx], next);
                if (scopeItems[idx] != null) scopeItems[idx].setEnable(next);
                syncScopeStates.run();
            });
            scopeCard.addView(sRow, matchWrap());
        }
        parent.addView(scopeCard, matchWrap());

        // 1. Live Badge Preview + Style + Color Card
        LinearLayout styleCard = createCard(activity, p);
        styleCard.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
        LinearLayout.LayoutParams scCardLp = matchWrap();
        scCardLp.topMargin = dp(activity, 12);

        TextView previewLabel = createSectionCaption(activity, p, mediumTf, rtl, Translator.get(Keys.DeletedBadgePreview));
        styleCard.addView(previewLabel, matchWrap());

        // Mock message bubble
        LinearLayout bubble = new LinearLayout(activity);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 8));
        GradientDrawable bubbleBg = new GradientDrawable();
        bubbleBg.setColor(p.light ? Color.argb(26, 28, 128, 232) : Color.argb(38, 88, 178, 255));
        bubbleBg.setCornerRadius(dp(activity, 14));
        bubble.setBackground(bubbleBg);
        LinearLayout.LayoutParams bubLp = matchWrap();
        bubLp.topMargin = dp(activity, 8);

        TextView sampleText = new TextView(activity);
        sampleText.setText(Translator.get(Keys.CopyAttrSampleMessage));
        sampleText.setTextColor(p.textPrimary);
        sampleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        sampleText.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        sampleText.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        bubble.addView(sampleText, matchWrap());

        final TextView previewTimeTv = new TextView(activity);
        previewTimeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        previewTimeTv.setTypeface(mediumTf);
        previewTimeTv.setGravity(Gravity.END);
        LinearLayout.LayoutParams ptLp = matchWrap();
        ptLp.topMargin = dp(activity, 4);
        bubble.addView(previewTimeTv, ptLp);
        styleCard.addView(bubble, bubLp);

        // Composable Badge Components (Trash Icon, Deleted Label, Deletion Time)
        TextView partsLbl = createSectionCaption(activity, p, mediumTf, rtl, Translator.get(Keys.DeletedBadgeComponents));
        LinearLayout.LayoutParams slLp = matchWrap();
        slLp.topMargin = dp(activity, 14);
        styleCard.addView(partsLbl, slLp);

        final LinearLayout partsList = new LinearLayout(activity);
        partsList.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable partsBoxBg = new GradientDrawable();
        partsBoxBg.setCornerRadius(dp(activity, 14));
        partsBoxBg.setColor(p.light ? Color.argb(12, 15, 23, 42) : Color.argb(20, 255, 255, 255));
        partsBoxBg.setStroke(Math.max(1, dp(activity, 0.75f)), p.divider);
        partsList.setBackground(partsBoxBg);
        partsList.setClipToOutline(true);
        LinearLayout.LayoutParams sgLp = matchWrap();
        sgLp.topMargin = dp(activity, 8);
        styleCard.addView(partsList, sgLp);

        // Color swatches
        TextView colorLbl = createSectionCaption(activity, p, mediumTf, rtl, Translator.get(Keys.DeletedBadgeColor));
        LinearLayout.LayoutParams clLp = matchWrap();
        clLp.topMargin = dp(activity, 14);
        styleCard.addView(colorLbl, clLp);

        final LinearLayout colorRow = new LinearLayout(activity);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        colorRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = matchWrap();
        crLp.topMargin = dp(activity, 8);
        styleCard.addView(colorRow, crLp);

        final long sampleDeletedAt = System.currentTimeMillis();
        final String sampleTimeHhmm = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(sampleDeletedAt));
        final String deletedWord = Translator.get(Keys.Deleted);

        final int[] partBits = {
                DeletedMessagesConfig.PART_ICON,
                DeletedMessagesConfig.PART_TEXT,
                DeletedMessagesConfig.PART_TIME
        };
        final String[] partLabels = {
                Translator.get(Keys.DeletedPartIcon),
                Translator.get(Keys.DeletedPartText),
                Translator.get(Keys.DeletedPartTime)
        };
        final UiDesign.PillSwitchView[] partSwitches = new UiDesign.PillSwitchView[3];
        final TextView[] partPreviewPills = new TextView[3];
        final Runnable[] renderBadgeControls = new Runnable[1];

        for (int i = 0; i < partBits.length; i++) {
            if (i > 0) {
                partsList.addView(CreditsSheet.createDivider(activity, p));
            }
            final int idx = i;
            final int bit = partBits[i];

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11));
            row.setBackground(UiDesign.createRowRipple(p.ripple));

            // Mini live component badge pill showing exactly what this switch adds (uniform size so labels align)
            TextView miniPill = new TextView(activity);
            miniPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            miniPill.setTypeface(mediumTf);
            miniPill.setSingleLine(true);
            miniPill.setGravity(Gravity.CENTER);
            miniPill.setMinWidth(dp(activity, 58));
            miniPill.setMinHeight(dp(activity, 26));
            miniPill.setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 4));
            GradientDrawable mpBg = new GradientDrawable();
            mpBg.setCornerRadius(dp(activity, 8));
            mpBg.setColor(p.light ? Color.argb(235, 255, 255, 255) : Color.argb(190, 22, 30, 42));
            miniPill.setBackground(mpBg);
            partPreviewPills[idx] = miniPill;

            TextView titleTv = new TextView(activity);
            titleTv.setText(partLabels[idx]);
            titleTv.setTextColor(p.textPrimary);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            titleTv.setTypeface(mediumTf);
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

            UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(
                    activity, DeletedMessagesConfig.isBadgePartEnabled(bit), p);
            partSwitches[idx] = sw;

            LinearLayout.LayoutParams mpLp = wrapWrap();
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
            if (rtl) {
                swLp.rightMargin = dp(activity, 12);
                mpLp.leftMargin = dp(activity, 10);
                row.addView(sw, swLp);
                row.addView(titleTv, tLp);
                row.addView(miniPill, mpLp);
            } else {
                mpLp.rightMargin = dp(activity, 10);
                tLp.rightMargin = dp(activity, 12);
                row.addView(miniPill, mpLp);
                row.addView(titleTv, tLp);
                row.addView(sw, swLp);
            }

            row.setOnClickListener(v -> {
                boolean currentlyOn = DeletedMessagesConfig.isBadgePartEnabled(bit);
                boolean changed = DeletedMessagesConfig.setBadgePartEnabled(bit, !currentlyOn);
                if (!changed) {
                    // Prevent disabling the last remaining active component
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    return;
                }
                sw.setChecked(!currentlyOn, true);
                MessageTimeModifier.refreshAllVisibleDeletedCells();
                if (renderBadgeControls[0] != null) renderBadgeControls[0].run();
            });
            partsList.addView(row, matchWrap());
        }

        renderBadgeControls[0] = () -> {
            int curParts = DeletedMessagesConfig.getBadgeParts();
            int curColorIdx = DeletedMessagesConfig.getColorPreset();
            int curColor = DeletedMessagesConfig.resolveBadgeColor(curColorIdx);
            boolean highlightOn = DeletedMessagesConfig.isHighlightBubble();

            // Live bubble highlight preview (tint + crisp stroke when enabled)
            if (highlightOn) {
                bubbleBg.setColor((curColor & 0x00FFFFFF) | (p.light ? 0x1A000000 : 0x26000000));
                bubbleBg.setStroke(Math.max(1, dp(activity, 1.3f)),
                        (curColor & 0x00FFFFFF) | (p.light ? 0x62000000 : 0x7A000000));
            } else {
                bubbleBg.setColor(p.light ? Color.argb(26, 28, 128, 232) : Color.argb(38, 88, 178, 255));
                bubbleBg.setStroke(0, Color.TRANSPARENT);
            }

            // Live composed bubble preview
            SpannableStringBuilder previewSsb = DeletedBadgeRenderer.buildBadgeSpannable(
                    deletedWord, curParts, sampleDeletedAt, curColor);
            int timeStart = previewSsb.length();
            previewSsb.append("  14:32");
            previewSsb.setSpan(new ForegroundColorSpan(p.textSecondary),
                    timeStart, previewSsb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            previewTimeTv.setText(previewSsb);

            // Sync each component row's tinted preview pill & switch
            boolean singleActive = Integer.bitCount(curParts) <= 1;
            for (int i = 0; i < partBits.length; i++) {
                boolean on = DeletedMessagesConfig.hasBadgePart(curParts, partBits[i]);
                partSwitches[i].setChecked(on, false);
                partSwitches[i].setAlpha(on && singleActive ? 0.65f : 1f);

                int pillColor = on ? curColor : p.textMuted;
                if (partBits[i] == DeletedMessagesConfig.PART_ICON) {
                    partPreviewPills[i].setText(DeletedBadgeRenderer.buildBadgeSpannable(
                            deletedWord, DeletedMessagesConfig.PART_ICON, sampleDeletedAt, pillColor));
                } else if (partBits[i] == DeletedMessagesConfig.PART_TEXT) {
                    partPreviewPills[i].setText(deletedWord);
                    partPreviewPills[i].setTextColor(pillColor);
                } else {
                    partPreviewPills[i].setText(sampleTimeHhmm);
                    partPreviewPills[i].setTextColor(pillColor);
                }
            }

            // Render 5 circular color swatches with clear active check indicator
            colorRow.removeAllViews();
            for (int i = 0; i < DeletedMessagesConfig.COLOR_PRESETS.length; i++) {
                final int idx = i;
                int swatchColor = DeletedMessagesConfig.COLOR_PRESETS[i];
                boolean selected = (idx == curColorIdx);
                View swatch = createColorSwatch(activity, p, swatchColor, selected, () -> {
                    DeletedMessagesConfig.setColorPreset(idx);
                    MessageTimeModifier.refreshAllVisibleDeletedCells();
                    renderBadgeControls[0].run();
                });
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 36));
                dLp.setMarginEnd(dp(activity, 10));
                colorRow.addView(swatch, dLp);
            }
        };
        renderBadgeControls[0].run();

        // Highlight Deleted Bubbles toggle (inline below color swatches so preview reacts live)
        View hlDiv = new View(activity);
        hlDiv.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams hlDivLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 0.75f)));
        hlDivLp.topMargin = dp(activity, 14);
        styleCard.addView(hlDiv, hlDivLp);

        View hlRow = buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.DeletedHighlightBubble),
                Translator.get(Keys.DeletedHighlightBubbleDesc),
                DeletedMessagesConfig.isHighlightBubble(),
                val -> {
                    DeletedMessagesConfig.setHighlightBubble(val);
                    renderBadgeControls[0].run();
                    MessageTimeModifier.refreshAllVisibleDeletedCells();
                });
        hlRow.setPadding(0, dp(activity, 12), 0, dp(activity, 2));
        styleCard.addView(hlRow, matchWrap());
        parent.addView(styleCard, scCardLp);

        // 2. Behavior Toggles & TTL Card
        LinearLayout behaviorCard = createCard(activity, p);
        LinearLayout.LayoutParams behLp = matchWrap();
        behLp.topMargin = dp(activity, 12);

        behaviorCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.DeletedArchiveToggle),
                Translator.get(Keys.DeletedArchiveToggleDesc),
                DeletedMessagesConfig.isArchiveEnabled(),
                DeletedMessagesConfig::setArchiveEnabled));
        behaviorCard.addView(CreditsSheet.createDivider(activity, p));

        behaviorCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.DeletedSaveMedia),
                Translator.get(Keys.DeletedSaveMediaDesc),
                DeletedMessagesConfig.isSaveMediaFiles(),
                DeletedMessagesConfig::setSaveMediaFiles));
        behaviorCard.addView(CreditsSheet.createDivider(activity, p));

        behaviorCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.DeletedIgnoreBots),
                Translator.get(Keys.DeletedIgnoreBotsDesc),
                DeletedMessagesConfig.isIgnoreBots(),
                DeletedMessagesConfig::setIgnoreBots));
        behaviorCard.addView(CreditsSheet.createDivider(activity, p));

        behaviorCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.DeletedIgnoreOwn),
                Translator.get(Keys.DeletedIgnoreOwnDesc),
                DeletedMessagesConfig.isIgnoreOwnMessages(),
                DeletedMessagesConfig::setIgnoreOwnMessages));
        behaviorCard.addView(CreditsSheet.createDivider(activity, p));

        // TTL selector block
        LinearLayout ttlBox = new LinearLayout(activity);
        ttlBox.setOrientation(LinearLayout.VERTICAL);
        ttlBox.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 14));
        ttlBox.addView(createSectionCaption(activity, p, mediumTf, rtl, Translator.get(Keys.DeletedAutoCleanup)), matchWrap());

        final WrapChipGroup ttlGroup = new WrapChipGroup(activity, 8f, 8f, rtl);
        LinearLayout.LayoutParams tgLp = matchWrap();
        tgLp.topMargin = dp(activity, 8);
        ttlBox.addView(ttlGroup, tgLp);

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
                            DeletedMessageDatabase db = DeletedMessageDatabase.getInstance();
                            if (db != null) db.pruneExpired(days);
                            mainHandler.post(onDataChanged);
                        });
                    }
                });
                ttlGroup.addView(chip, wrapWrap());
            }
        };
        renderTtl[0].run();
        behaviorCard.addView(ttlBox, matchWrap());
        parent.addView(behaviorCard, behLp);

        // 3. Excluded Chats Card
        LinearLayout excludedCard = createCard(activity, p);
        excludedCard.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
        LinearLayout.LayoutParams exLp = matchWrap();
        exLp.topMargin = dp(activity, 12);

        LinearLayout exHeader = new LinearLayout(activity);
        exHeader.setOrientation(LinearLayout.HORIZONTAL);
        exHeader.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        exHeader.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout exTitles = new LinearLayout(activity);
        exTitles.setOrientation(LinearLayout.VERTICAL);
        TextView exTitle = new TextView(activity);
        exTitle.setText(Translator.get(Keys.DeletedExcludedChats));
        exTitle.setTextColor(p.textPrimary);
        exTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        exTitle.setTypeface(mediumTf);
        exTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        exTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        exTitles.addView(exTitle, matchWrap());

        TextView exDesc = new TextView(activity);
        exDesc.setText(Translator.get(Keys.DeletedExcludedChatsDesc));
        exDesc.setTextColor(p.textSecondary);
        exDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        exDesc.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        exDesc.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        exTitles.addView(exDesc, matchWrap());
        exHeader.addView(exTitles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView addExBtn = createMiniActionPill(activity, p, mediumTf,
                Translator.get(Keys.DeletedAddExcludedChat), p.accentBlue, p.accentSoft);
        LinearLayout.LayoutParams addExLp = wrapWrap();
        addExLp.setMarginStart(dp(activity, 8));
        exHeader.addView(addExBtn, addExLp);
        excludedCard.addView(exHeader, matchWrap());

        final WrapChipGroup excludedChips = new WrapChipGroup(activity, 8f, 8f, rtl);
        LinearLayout.LayoutParams ecLp = matchWrap();
        ecLp.topMargin = dp(activity, 10);
        excludedCard.addView(excludedChips, ecLp);

        final Runnable[] renderExcluded = new Runnable[1];
        renderExcluded[0] = () -> {
            excludedChips.removeAllViews();
            Map<Long, String> map = DeletedMessagesConfig.getExcludedDialogs();
            if (map.isEmpty()) {
                TextView none = new TextView(activity);
                none.setText(Translator.get(Keys.DeletedNoExcludedChats));
                none.setTextColor(p.textMuted);
                none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                excludedChips.addView(none, wrapWrap());
                return;
            }
            for (Map.Entry<Long, String> e : map.entrySet()) {
                final long did = e.getKey();
                String lbl = e.getValue() + "  \u00D7";
                TextView chip = createMiniActionPill(activity, p, mediumTf, lbl, p.textPrimary, p.nativeMutedPillBg);
                chip.setOnClickListener(v -> {
                    DeletedMessagesConfig.removeExcludedDialog(did);
                    renderExcluded[0].run();
                });
                excludedChips.addView(chip, wrapWrap());
            }
        };
        renderExcluded[0].run();

        addExBtn.setOnClickListener(v -> openExcludeChatPicker(
                activity, sheet, tabBar, p, mediumTf, rtl, renderExcluded[0]));

        parent.addView(excludedCard, exLp);

        // 4. Danger / Clear Actions Card
        LinearLayout clearCard = createCard(activity, p);
        LinearLayout.LayoutParams clCardLp = matchWrap();
        clCardLp.topMargin = dp(activity, 12);

        int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;
        clearCard.addView(buildActionRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.DeletedClearArchiveOnly), p.textPrimary, () ->
                        new UiDialog.Builder(activity)
                                .setTitle(Translator.get(Keys.DeletedClearArchiveOnly))
                                .setMessage(Translator.get(Keys.DeletedClearArchiveConfirm))
                                .setPositiveButton(Translator.get(Keys.ClearAction), () ->
                                        MessageStorage.getStorage().post(() -> {
                                            DeletedMessageDatabase db = DeletedMessageDatabase.getInstance();
                                            int removed = db != null ? db.clearAccount(account) : 0;
                                            mainHandler.post(() -> {
                                                if (dismissed.get()) return;
                                                String msg = removed > 0
                                                        ? String.format(Locale.getDefault(), Translator.get(Keys.ClearedDeletedCount), removed)
                                                        : Translator.get(Keys.NoDeletedMessages);
                                                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                                                onDataChanged.run();
                                            });
                                        }))
                                .setNegativeButton(Translator.get(Keys.Cancel), null)
                                .show()));
        clearCard.addView(CreditsSheet.createDivider(activity, p));
        clearCard.addView(buildActionRow(activity, p, mediumTf, rtl,
                Translator.get(Keys.ClearDeletedMessages), dangerFg, () ->
                        new UiDialog.Builder(activity)
                                .setTitle(Translator.get(Keys.ClearDeletedMessages))
                                .setMessage(Translator.get(Keys.ClearDeletedConfirm))
                                .setPositiveButton(Translator.get(Keys.ClearAction), () ->
                                        MessageStorage.clearAllDeletedMessages(
                                                MessagesStorage.getInstance(account), count -> {
                                                    if (dismissed.get()) return;
                                                    String msg = count > 0
                                                            ? String.format(Locale.getDefault(), Translator.get(Keys.ClearedDeletedCount), count)
                                                            : Translator.get(Keys.NoDeletedMessages);
                                                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                                                    onDataChanged.run();
                                                }))
                                .setNegativeButton(Translator.get(Keys.Cancel), null)
                                .show()));

        parent.addView(clearCard, clCardLp);
    }

    private static void openExcludeChatPicker(
            final Activity activity,
            final UiBottomSheet sheet,
            final View tabBar,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final Runnable onUpdated) {

        tabBar.setVisibility(View.GONE);
        LinearLayout page = sheet.pushPage(Translator.get(Keys.DeletedExcludedChats), () -> {
            tabBar.setVisibility(View.VISIBLE);
            if (onUpdated != null) onUpdated.run();
        });
        if (page == null) {
            tabBar.setVisibility(View.VISIBLE);
            return;
        }

        final List<MessageSnapshotExtractor.LocalDialogInfo> dialogs = MessageSnapshotExtractor.listLocalDialogs();

        EditText filterEt = UiDialog.createEditText(activity, Translator.get(Keys.DeletedSearchHint), InputType.TYPE_CLASS_TEXT);
        page.addView(filterEt, matchWrap());

        final LinearLayout listCard = createCard(activity, p);
        LinearLayout.LayoutParams lcLp = matchWrap();
        lcLp.topMargin = dp(activity, 10);
        page.addView(listCard, lcLp);

        final Runnable[] renderList = new Runnable[1];
        renderList[0] = () -> {
            listCard.removeAllViews();
            String q = filterEt.getText() != null ? filterEt.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
            Map<Long, String> excluded = DeletedMessagesConfig.getExcludedDialogs();
            int shown = 0;
            for (final MessageSnapshotExtractor.LocalDialogInfo info : dialogs) {
                if (!q.isEmpty()) {
                    String titleL = info.title != null ? info.title.toLowerCase(Locale.ROOT) : "";
                    String unL = info.username != null ? info.username.toLowerCase(Locale.ROOT) : "";
                    if (!titleL.contains(q) && !unL.contains(q) && !String.valueOf(info.dialogId).contains(q)) {
                        continue;
                    }
                }
                if (shown > 0) {
                    listCard.addView(CreditsSheet.createDivider(activity, p));
                }
                boolean isEx = excluded.containsKey(info.dialogId);
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(activity, 16), dp(activity, 11), dp(activity, 16), dp(activity, 11));
                row.setBackground(UiDesign.createRowRipple(p.ripple));

                LinearLayout textCol = new LinearLayout(activity);
                textCol.setOrientation(LinearLayout.VERTICAL);
                TextView t = new TextView(activity);
                t.setText(info.title);
                t.setTextColor(p.textPrimary);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                t.setTypeface(mediumTf);
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                t.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                textCol.addView(t, matchWrap());

                TextView sub = new TextView(activity);
                sub.setText(info.username != null && !info.username.isEmpty()
                        ? ("@" + info.username + " \u00B7 " + info.dialogId)
                        : String.valueOf(info.dialogId));
                sub.setTextColor(p.textSecondary);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                sub.setSingleLine(true);
                sub.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                sub.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                textCol.addView(sub, matchWrap());

                UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, isEx, p);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
                if (rtl) {
                    sLp.rightMargin = dp(activity, 12);
                    row.addView(sw, sLp);
                    row.addView(textCol, tLp);
                } else {
                    tLp.rightMargin = dp(activity, 12);
                    row.addView(textCol, tLp);
                    row.addView(sw, sLp);
                }

                row.setOnClickListener(v -> {
                    boolean nowExcluded = !DeletedMessagesConfig.isDialogExcluded(info.dialogId);
                    if (nowExcluded) {
                        DeletedMessagesConfig.addExcludedDialog(info.dialogId, info.title);
                    } else {
                        DeletedMessagesConfig.removeExcludedDialog(info.dialogId);
                    }
                    sw.setChecked(nowExcluded, true);
                    if (onUpdated != null) onUpdated.run();
                });

                listCard.addView(row, matchWrap());
                shown++;
                if (shown >= 80) break;
            }
            if (shown == 0) {
                TextView empty = new TextView(activity);
                empty.setText(Translator.get(Keys.DeletedNoExcludedChats));
                empty.setTextColor(p.textMuted);
                empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(activity, 16), dp(activity, 20), dp(activity, 16), dp(activity, 20));
                listCard.addView(empty, matchWrap());
            }
        };
        renderList[0].run();

        filterEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { renderList[0].run(); }
        });
    }

    // =========================================================================
    // IMPORT / EXPORT HELPERS
    // =========================================================================

    private static void showImportJsonDialog(
            final Activity activity,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onImported) {
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);

        TextView pickFileBtn = createMiniActionPill(activity, p, mediumTf,
                Translator.get(Keys.DeletedImportChooseFile), p.accentBlue, p.accentSoft);
        pickFileBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42));
        pickLp.bottomMargin = dp(activity, 10);
        container.addView(pickFileBtn, pickLp);

        EditText input = UiDialog.createEditText(
                activity, Translator.get(Keys.DeletedImportHint),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setSingleLine(false);
        input.setMinLines(4);
        input.setMaxLines(8);
        input.setGravity(Gravity.TOP | Gravity.START);
        container.addView(input, matchWrap());

        // Pre-fill from clipboard if it looks like a TeleVip deleted-messages JSON export
        try {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(activity);
                if (clip != null) {
                    String s = clip.toString().trim();
                    if (s.startsWith("{") && s.contains("\"entries\"")) {
                        input.setText(s);
                    }
                }
            }
        } catch (Throwable ignored) {}

        final Dialog[] dlgHolder = new Dialog[1];
        pickFileBtn.setOnClickListener(v -> {
            if (dlgHolder[0] != null) {
                try { dlgHolder[0].dismiss(); } catch (Throwable ignored) {}
            }
            launchJsonFilePicker(activity, uri ->
                    importJsonFromUri(activity, uri, account, mainHandler, dismissed, toastView, hideToastHolder, onImported));
        });

        dlgHolder[0] = new UiDialog.Builder(activity)
                .setTitle(Translator.get(Keys.DeletedImportJson))
                .setView(container)
                .setPositiveButton(Translator.get(Keys.Done), () -> {
                    final String json = input.getText() != null ? input.getText().toString().trim() : "";
                    if (json.isEmpty()) return;
                    importJsonStringAsync(activity, json, account, mainHandler, dismissed, toastView, hideToastHolder, onImported);
                })
                .setNegativeButton(Translator.get(Keys.Cancel), null)
                .show();
    }

    private static void importJsonFromUri(
            final Activity activity,
            final Uri uri,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onImported) {
        if (uri == null) return;
        MessageStorage.getStorage().post(() -> {
            String json = null;
            try (InputStream is = activity.getContentResolver().openInputStream(uri)) {
                json = DeletedMessageDatabase.readUtf8Stream(is, MAX_IMPORT_JSON_BYTES);
            } catch (Throwable t) {
                Logger.e(t);
            }
            if (json == null || json.trim().isEmpty()) {
                postImportFeedback(activity, mainHandler, dismissed, toastView, hideToastHolder,
                        Translator.get(Keys.DeletedImportFailed), null);
                return;
            }
            importJsonStringOnStorageThread(activity, json, account, mainHandler, dismissed, toastView, hideToastHolder, onImported);
        });
    }

    private static void importJsonStringAsync(
            final Activity activity,
            final String json,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onImported) {
        MessageStorage.getStorage().post(() ->
                importJsonStringOnStorageThread(activity, json, account, mainHandler, dismissed, toastView, hideToastHolder, onImported));
    }

    private static void importJsonStringOnStorageThread(
            final Activity activity,
            final String json,
            final int account,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onImported) {
        List<DeletedMessageDatabase.DeletedEntry> parsed =
                DeletedMessageDatabase.parseEntriesFromJson(json, account);
        if (parsed.isEmpty()) {
            postImportFeedback(activity, mainHandler, dismissed, toastView, hideToastHolder,
                    Translator.get(Keys.DeletedImportFailed), null);
            return;
        }
        DeletedMessageDatabase db = DeletedMessageDatabase.getInstance();
        int saved = 0;
        if (db != null) {
            for (DeletedMessageDatabase.DeletedEntry e : parsed) {
                db.saveEntrySync(e);
                saved++;
            }
        }
        String msg = String.format(Locale.getDefault(), Translator.get(Keys.DeletedImportSuccess), saved);
        postImportFeedback(activity, mainHandler, dismissed, toastView, hideToastHolder, msg, onImported);
    }

    private static void postImportFeedback(
            final Activity activity,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final String msg,
            final Runnable onSuccess) {
        mainHandler.post(() -> {
            if (!dismissed.get()) {
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                if (onSuccess != null) onSuccess.run();
            } else if (!activity.isFinishing()) {
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static void launchJsonFilePicker(Activity activity, UriPickCallback callback) {
        if (activity == null || activity.isFinishing() || callback == null) return;
        ensureActivityResultHook(activity);
        pendingUriCallback = callback;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            activity.startActivityForResult(intent, REQ_IMPORT_JSON);
            return;
        } catch (Throwable ignored) {}

        try {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.addCategory(Intent.CATEGORY_OPENABLE);
            fallback.setType("*/*");
            activity.startActivityForResult(fallback, REQ_IMPORT_JSON);
        } catch (Throwable t) {
            pendingUriCallback = null;
            Logger.e(t);
            Toast.makeText(activity, Translator.get(Keys.DeletedImportFailed), Toast.LENGTH_SHORT).show();
        }
    }

    private static void ensureActivityResultHook(Activity activity) {
        Method target = null;
        for (Class<?> c = activity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Method m = ReflectHelper.findMethodExactIfExists(c, "onActivityResult", int.class, int.class, Intent.class);
            if (m != null) {
                target = m;
                break;
            }
        }
        if (target == null || !HOOKED_ACTIVITY_RESULT_METHODS.add(target)) return;
        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 3) return;
                if (!(param.args[0] instanceof Integer)) return;
                int reqCode = (Integer) param.args[0];
                if (reqCode != REQ_IMPORT_JSON) return;

                param.setResult(null);
                UriPickCallback cb = pendingUriCallback;
                pendingUriCallback = null;
                if (cb == null) return;
                int resultCode = (param.args[1] instanceof Integer) ? (Integer) param.args[1] : Activity.RESULT_CANCELED;
                Intent data = (param.args[2] instanceof Intent) ? (Intent) param.args[2] : null;
                if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                    cb.onUriSelected(data.getData());
                }
            }
        });
    }

    private static String writeJsonToDownloadsOrInternal(Context ctx, String fileName, String json) {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                ContentResolver cr = ctx.getContentResolver();
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    boolean wrote = false;
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os != null) {
                            os.write(bytes);
                            os.flush();
                            wrote = true;
                            return "Downloads/" + fileName;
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
            File outFile = new File(MessageStorage.getStorageFile(), fileName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(bytes);
                fos.flush();
            }
            return outFile.getName();
        } catch (Throwable ignored) {
            return null;
        }
    }

    // =========================================================================
    // UI COMPONENT HELPERS
    // =========================================================================

    private interface BoolConsumer {
        void accept(boolean value);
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
        row.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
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

    private static View createColorSwatch(
            Activity activity,
            UiDesign.Palette p,
            int swatchColor,
            boolean selected,
            Runnable onClick) {
        FrameLayout wrap = new FrameLayout(activity);
        if (selected) {
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(Color.TRANSPARENT);
            ring.setStroke(dp(activity, 2f), swatchColor);
            wrap.setBackground(ring);
        }
        View dot = new ColorDotView(activity, swatchColor, selected);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                dp(activity, 28), dp(activity, 28), Gravity.CENTER);
        wrap.addView(dot, dotLp);
        UiDesign.attachPressScale(wrap);
        wrap.setOnClickListener(v -> onClick.run());
        return wrap;
    }

    private static final class ColorDotView extends View {
        private final int fillColor;
        private final boolean checked;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path checkPath = new Path();

        ColorDotView(Context ctx, int fillColor, boolean checked) {
            super(ctx);
            this.fillColor = fillColor;
            this.checked = checked;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = Math.min(w, h) * 0.5f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(fillColor);
            canvas.drawCircle(w * 0.5f, h * 0.5f, r, paint);
            if (checked) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(Math.max(2f, w * 0.095f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                checkPath.reset();
                checkPath.moveTo(w * 0.28f, h * 0.52f);
                checkPath.lineTo(w * 0.44f, h * 0.67f);
                checkPath.lineTo(w * 0.73f, h * 0.35f);
                canvas.drawPath(checkPath, paint);
            }
        }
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

    private static void copyToClipboard(Context ctx, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Deleted Message", text));
            }
        } catch (Throwable ignored) {}
    }

    private static String formatSize(long bytes) {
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
