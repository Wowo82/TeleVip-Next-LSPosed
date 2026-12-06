package com.magiii.televipnext.features.messages;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.Database.DeletedMediaVault;
import com.magiii.televipnext.Database.DeletedMessageDatabase;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.settings.ui.UiBottomSheet;
import com.magiii.televipnext.settings.ui.UiDesign;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-chat modal bottom sheet displaying complete deletion metadata (chat, sender, ID, sent time,
 * exact deletion time, elapsed delta, media tag, inline saved image/audio preview, and full archived
 * text) with 1-tap Jump, Copy, Open/Save Media, and Delete Locally actions.
 */
public final class DeletedMessageDetailsSheet {

    private static final int DANGER_LIGHT = 0xFFD93025;
    private static final int DANGER_DARK = 0xFFFF6B6B;
    private static final int DANGER_BG_LIGHT = 0x1AD93025;
    private static final int DANGER_BG_DARK = 0x26FF6B6B;
    private static final int MAX_PREVIEW_DIM_PX = 720;

    private DeletedMessageDetailsSheet() {}

    public static void show(
            Context ctx,
            final int account,
            final long dialogId,
            final long channelId,
            final int msgId,
            final long fallbackSenderId,
            final String fallbackText,
            final String fallbackMedia,
            final long fallbackSentAtSec) {
        final Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        MessageStorage.getStorage().post(() -> {
            DeletedMessageDatabase.DeletedEntry dbEntry = null;
            try {
                DeletedMessageDatabase db = DeletedMessageDatabase.getInstance();
                if (db != null) {
                    dbEntry = db.getEntry(account, dialogId, msgId, channelId > 0L);
                }
            } catch (Throwable ignored) {}

            final DeletedMessageDatabase.DeletedEntry resolved = mergeWithFallback(
                    dbEntry, account, dialogId, channelId, msgId,
                    fallbackSenderId, fallbackText, fallbackMedia, fallbackSentAtSec);

            mainHandler.post(() -> {
                if (!activity.isFinishing()) {
                    presentSheetInternal(activity, resolved, channelId, null, null);
                }
            });
        });
    }

    public static void showEntry(Context ctx, DeletedMessageDatabase.DeletedEntry entry, Runnable onDeleted) {
        showEntry(ctx, entry, onDeleted, null);
    }

    public static void showEntry(
            Context ctx,
            DeletedMessageDatabase.DeletedEntry entry,
            Runnable onDeleted,
            Runnable onJump) {
        if (entry == null) return;
        final Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;
        long chId = (entry.isChannel && entry.dialogId < 0L) ? -entry.dialogId : 0L;
        presentSheetInternal(activity, entry, chId, onDeleted, onJump);
    }

    private static DeletedMessageDatabase.DeletedEntry mergeWithFallback(
            DeletedMessageDatabase.DeletedEntry dbEntry,
            int account,
            long dialogId,
            long channelId,
            int msgId,
            long fallbackSenderId,
            String fallbackText,
            String fallbackMedia,
            long fallbackSentAtSec) {
        long effDialogId = (dbEntry != null && dbEntry.dialogId != 0L) ? dbEntry.dialogId : dialogId;
        long effSenderId = (dbEntry != null && dbEntry.senderId != 0L) ? dbEntry.senderId : fallbackSenderId;
        String dialogTitle = (dbEntry != null && !dbEntry.dialogTitle.isEmpty())
                ? dbEntry.dialogTitle
                : MessageStorage.resolvePeerTitleForAccount(account, effDialogId);
        String senderName = (dbEntry != null && !dbEntry.senderName.isEmpty())
                ? dbEntry.senderName
                : MessageStorage.resolvePeerTitleForAccount(account, effSenderId);
        String text = (dbEntry != null && !dbEntry.messageText.isEmpty())
                ? dbEntry.messageText
                : (fallbackText != null ? fallbackText.trim() : "");
        String media = (dbEntry != null && !dbEntry.mediaSummary.isEmpty())
                ? dbEntry.mediaSummary
                : (fallbackMedia != null ? fallbackMedia.trim() : "");
        long sentAtSec = (dbEntry != null && dbEntry.sentAtSec > 0L) ? dbEntry.sentAtSec : fallbackSentAtSec;
        long deletedAtMs = dbEntry != null ? dbEntry.deletedAtMs : 0L;
        boolean isChannel = dbEntry != null ? dbEntry.isChannel : (channelId > 0L);
        if (deletedAtMs <= 0L) {
            deletedAtMs = DeletedMessageDatabase.getCachedDeletedAtMs(account, effDialogId, msgId, isChannel);
        }
        String mediaPath = dbEntry != null ? dbEntry.mediaPath : "";

        return new DeletedMessageDatabase.DeletedEntry(
                account, effDialogId, msgId, effSenderId, senderName, dialogTitle,
                text, media, sentAtSec, deletedAtMs, isChannel,
                dbEntry != null ? dbEntry.rawData : null,
                mediaPath);
    }

    private static void presentSheetInternal(
            final Activity activity,
            final DeletedMessageDatabase.DeletedEntry entry,
            final long channelId,
            final Runnable onDeleted,
            final Runnable onJump) {
        try {
            UiDesign.Palette p = UiDesign.Palette.of(Theme.isLight());
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            boolean rtl = Translator.isRtl();
            Handler mainHandler = new Handler(Looper.getMainLooper());
            Runnable[] hideToast = new Runnable[1];
            AtomicBoolean dismissed = new AtomicBoolean(false);
            MediaPlayer[] activePlayer = new MediaPlayer[1];
            Runnable[] progressTicker = new Runnable[1];

            String subtitle = !entry.dialogTitle.isEmpty()
                    ? entry.dialogTitle
                    : (entry.dialogId != 0L ? ("ID " + entry.dialogId) : null);
            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.DeletedMessageInfo), subtitle, 0.88f, 660);
            TextView toastView = sheet.attachToastOverlay();
            LinearLayout content = sheet.content;

            // 1. Metadata Card
            LinearLayout metaCard = createCard(activity, p);
            boolean hasRow = false;

            if (!entry.dialogTitle.isEmpty() || entry.dialogId != 0L) {
                String chatVal = !entry.dialogTitle.isEmpty()
                        ? (entry.dialogId != 0L ? (entry.dialogTitle + " (" + entry.dialogId + ")") : entry.dialogTitle)
                        : String.valueOf(entry.dialogId);
                addMetaRow(activity, metaCard, p, mediumTf, rtl, Translator.get(Keys.CopyAttrChat), chatVal, 0, hasRow);
                hasRow = true;
            }

            if (!entry.senderName.isEmpty() || entry.senderId != 0L) {
                String senderVal = !entry.senderName.isEmpty()
                        ? (entry.senderId != 0L ? (entry.senderName + " (" + entry.senderId + ")") : entry.senderName)
                        : String.valueOf(entry.senderId);
                addMetaRow(activity, metaCard, p, mediumTf, rtl, Translator.get(Keys.CopyAttrSender), senderVal, 0, hasRow);
                hasRow = true;
            }

            addMetaRow(activity, metaCard, p, mediumTf, rtl, Translator.get(Keys.CopyAttrMessageId),
                    "#" + entry.msgId, 0, hasRow);
            hasRow = true;

            SimpleDateFormat fullFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
            if (entry.sentAtSec > 0L) {
                addMetaRow(activity, metaCard, p, mediumTf, rtl, Translator.get(Keys.DeletedSentAt),
                        fullFmt.format(new Date(entry.sentAtSec * 1000L)), 0, hasRow);
                hasRow = true;
            }

            if (entry.deletedAtMs > 0L) {
                int badgeColor = DeletedMessagesConfig.resolveActiveBadgeColor();
                addMetaRow(activity, metaCard, p, mediumTf, rtl, Translator.get(Keys.DeletedAtLabel),
                        fullFmt.format(new Date(entry.deletedAtMs)), badgeColor, hasRow);
                hasRow = true;

                String delta = DeletedMessagesConfig.formatDeletionDelta(entry.sentAtSec, entry.deletedAtMs);
                if (!delta.isEmpty()) {
                    addMetaRow(activity, metaCard, p, mediumTf, rtl, Translator.get(Keys.DeletedAfterLabel),
                            delta, badgeColor, hasRow);
                }
            }

            if (!entry.mediaSummary.isEmpty()) {
                addMetaRow(activity, metaCard, p, mediumTf, rtl, Translator.get(Keys.DeletedMediaLabel),
                        entry.mediaSummary, p.accentBlue, hasRow);
            }

            content.addView(metaCard, matchWrap());

            // 2. Saved Media Preview / Audio Player Card (when locally backed up in Vault)
            if (DeletedMediaVault.hasSavedFile(entry.mediaPath)) {
                LinearLayout mediaCard = buildSavedMediaCard(
                        activity, p, mediumTf, rtl, entry.mediaPath,
                        mainHandler, dismissed, toastView, hideToast, activePlayer, progressTicker);
                LinearLayout.LayoutParams mcLp = matchWrap();
                mcLp.topMargin = dp(activity, 12);
                content.addView(mediaCard, mcLp);
            }

            // 3. Message Text Card
            LinearLayout textCard = createCard(activity, p);
            textCard.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));

            TextView msgTv = new TextView(activity);
            if (!entry.messageText.isEmpty()) {
                msgTv.setText(entry.messageText);
                msgTv.setTextColor(p.textPrimary);
                msgTv.setTextIsSelectable(true);
            } else {
                String fallbackDisplay = !entry.mediaSummary.isEmpty()
                        ? entry.mediaSummary
                        : Translator.get(Keys.DeletedNoText);
                msgTv.setText(fallbackDisplay);
                msgTv.setTextColor(p.textSecondary);
            }
            msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            msgTv.setLineSpacing(dp(activity, 2.5f), 1f);
            msgTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            msgTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            textCard.addView(msgTv, matchWrap());

            LinearLayout.LayoutParams textCardLp = matchWrap();
            textCardLp.topMargin = dp(activity, 12);
            content.addView(textCard, textCardLp);

            // 4. Action Buttons (Jump + Copy + Delete Locally)
            final String copyPayload = !entry.messageText.isEmpty() ? entry.messageText : entry.mediaSummary;
            boolean hasJump = (onJump != null);
            boolean hasCopy = !copyPayload.isEmpty();

            int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;
            int dangerBg = p.light ? DANGER_BG_LIGHT : DANGER_BG_DARK;

            TextView jumpBtn = null;
            if (hasJump) {
                jumpBtn = createActionPill(activity, p, mediumTf, Translator.get(Keys.DeletedJumpToMessage),
                        p.nativeChipOnText, p.nativeChipOnBg);
                jumpBtn.setOnClickListener(v -> {
                    sheet.dismiss();
                    onJump.run();
                });
            }

            TextView copyBtn = null;
            if (hasCopy) {
                copyBtn = createActionPill(activity, p, mediumTf, Translator.get(Keys.CopyAction),
                        p.accentBlue, p.accentSoft);
                copyBtn.setOnClickListener(v -> {
                    copyToClipboard(activity, copyPayload);
                    UiBottomSheet.showToast(toastView, mainHandler, hideToast, Translator.get(Keys.FilterCopiedToClipboard));
                });
            }

            TextView deleteBtn = createActionPill(activity, p, mediumTf, Translator.get(Keys.DeleteLocally),
                    dangerFg, dangerBg);
            deleteBtn.setOnClickListener(v -> {
                MessageStorage.deleteLocalMessage(
                        MessagesStorage.getInstance(entry.account),
                        entry.dialogId,
                        channelId,
                        entry.msgId,
                        () -> {
                            if (onDeleted != null) onDeleted.run();
                        });
                sheet.dismiss();
            });

            if (hasJump && hasCopy) {
                LinearLayout topActions = new LinearLayout(activity);
                topActions.setOrientation(LinearLayout.HORIZONTAL);
                topActions.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
                LinearLayout.LayoutParams topLp = matchWrap();
                topLp.topMargin = dp(activity, 14);

                LinearLayout.LayoutParams jLp = new LinearLayout.LayoutParams(0, dp(activity, 44), 1f);
                jLp.setMarginEnd(dp(activity, 8));
                topActions.addView(jumpBtn, jLp);
                topActions.addView(copyBtn, new LinearLayout.LayoutParams(0, dp(activity, 44), 1f));
                content.addView(topActions, topLp);

                LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 44));
                delLp.topMargin = dp(activity, 8);
                content.addView(deleteBtn, delLp);
            } else {
                LinearLayout actionsRow = new LinearLayout(activity);
                actionsRow.setOrientation(LinearLayout.HORIZONTAL);
                actionsRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
                LinearLayout.LayoutParams actionsLp = matchWrap();
                actionsLp.topMargin = dp(activity, 14);

                TextView primaryBtn = hasJump ? jumpBtn : copyBtn;
                if (primaryBtn != null) {
                    LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(activity, 44), 1f);
                    pLp.setMarginEnd(dp(activity, 8));
                    actionsRow.addView(primaryBtn, pLp);
                }
                actionsRow.addView(deleteBtn, new LinearLayout.LayoutParams(0, dp(activity, 44), 1f));
                content.addView(actionsRow, actionsLp);
            }

            sheet.dialog.setOnDismissListener(d -> {
                dismissed.set(true);
                if (hideToast[0] != null) {
                    mainHandler.removeCallbacks(hideToast[0]);
                    hideToast[0] = null;
                }
                if (progressTicker[0] != null) {
                    mainHandler.removeCallbacks(progressTicker[0]);
                    progressTicker[0] = null;
                }
                releasePlayerSafe(activePlayer);
            });
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static LinearLayout buildSavedMediaCard(
            final Activity activity,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final String mediaPath,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToast,
            final MediaPlayer[] activePlayer,
            final Runnable[] progressTicker) {
        final File mediaFile = new File(mediaPath);
        LinearLayout card = createCard(activity, p);
        card.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));

        // Inline sampled image preview
        if (DeletedMediaVault.isImageFile(mediaPath)) {
            final ImageView iv = new ImageView(activity);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(dp(activity, 240));
            GradientDrawable imgBg = new GradientDrawable();
            imgBg.setColor(p.nativeMutedPillBg);
            imgBg.setCornerRadius(dp(activity, 12));
            iv.setBackground(imgBg);
            iv.setClipToOutline(true);
            iv.setVisibility(View.GONE);
            LinearLayout.LayoutParams imgLp = matchWrap();
            imgLp.bottomMargin = dp(activity, 10);
            card.addView(iv, imgLp);

            MessageStorage.getStorage().post(() -> {
                final Bitmap bmp = DeletedMediaVault.decodeSampledBitmap(mediaPath, MAX_PREVIEW_DIM_PX);
                if (bmp == null) return;
                mainHandler.post(() -> {
                    if (dismissed.get() || activity.isFinishing()) {
                        bmp.recycle();
                        return;
                    }
                    iv.setImageBitmap(bmp);
                    iv.setVisibility(View.VISIBLE);
                });
            });
        } else if (DeletedMediaVault.isAudioFile(mediaPath)) {
            // Inline MediaPlayer audio / voice note player
            LinearLayout audioRow = new LinearLayout(activity);
            audioRow.setOrientation(LinearLayout.HORIZONTAL);
            audioRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            audioRow.setGravity(Gravity.CENTER_VERTICAL);
            audioRow.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 12), dp(activity, 8));
            GradientDrawable audioBg = new GradientDrawable();
            audioBg.setColor(p.nativeMutedPillBg);
            audioBg.setCornerRadius(dp(activity, 12));
            audioRow.setBackground(audioBg);

            final String playLabel = "\u25B6  " + Translator.get(Keys.DeletedMediaPlay);
            final String pauseLabel = "\u23F8  " + Translator.get(Keys.DeletedMediaPause);

            final TextView playBtn = createActionPill(activity, p, mediumTf, playLabel, p.accentBlue, p.accentSoft);
            playBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            playBtn.setMinimumHeight(dp(activity, 34));
            playBtn.setPadding(dp(activity, 14), dp(activity, 6), dp(activity, 14), dp(activity, 6));

            final TextView timeTv = new TextView(activity);
            timeTv.setText("0:00");
            timeTv.setTextColor(p.textSecondary);
            timeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            timeTv.setTypeface(mediumTf);
            timeTv.setGravity(rtl ? Gravity.LEFT : Gravity.RIGHT);
            timeTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

            LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 34));
            pbLp.setMarginEnd(dp(activity, 10));
            audioRow.addView(playBtn, pbLp);
            audioRow.addView(timeTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final Runnable stopTick = () -> {
                if (progressTicker[0] != null) {
                    mainHandler.removeCallbacks(progressTicker[0]);
                    progressTicker[0] = null;
                }
            };
            final Runnable tick = new Runnable() {
                @Override
                public void run() {
                    MediaPlayer mp = activePlayer[0];
                    if (dismissed.get() || mp == null) return;
                    try {
                        if (mp.isPlaying()) {
                            int pos = Math.max(0, mp.getCurrentPosition());
                            int dur = Math.max(0, mp.getDuration());
                            timeTv.setText(formatAudioMs(pos) + " / " + formatAudioMs(dur));
                            mainHandler.postDelayed(this, 250L);
                        }
                    } catch (Throwable ignored) {}
                }
            };

            playBtn.setOnClickListener(v -> {
                try {
                    MediaPlayer mp = activePlayer[0];
                    if (mp != null && mp.isPlaying()) {
                        mp.pause();
                        stopTick.run();
                        playBtn.setText(playLabel);
                        return;
                    }
                    if (mp == null) {
                        mp = new MediaPlayer();
                        mp.setDataSource(mediaPath);
                        mp.prepare();
                        final MediaPlayer created = mp;
                        created.setOnCompletionListener(done -> {
                            stopTick.run();
                            if (!dismissed.get()) {
                                playBtn.setText(playLabel);
                                int dur = 0;
                                try { dur = Math.max(0, done.getDuration()); } catch (Throwable ignored) {}
                                timeTv.setText("0:00 / " + formatAudioMs(dur));
                            }
                        });
                        activePlayer[0] = created;
                    }
                    mp.start();
                    playBtn.setText(pauseLabel);
                    stopTick.run();
                    progressTicker[0] = tick;
                    mainHandler.post(tick);
                } catch (Throwable t) {
                    Logger.e(t);
                    releasePlayerSafe(activePlayer);
                    playBtn.setText(playLabel);
                    UiBottomSheet.showToast(toastView, mainHandler, hideToast, Translator.get(Keys.DeletedExportFailed));
                }
            });

            LinearLayout.LayoutParams arLp = matchWrap();
            arLp.bottomMargin = dp(activity, 10);
            card.addView(audioRow, arLp);
        }

        // Media info + Open / Export button row
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout infoCol = new LinearLayout(activity);
        infoCol.setOrientation(LinearLayout.VERTICAL);

        TextView savedBadge = new TextView(activity);
        savedBadge.setText(Translator.get(Keys.DeletedMediaSaved));
        savedBadge.setTextColor(p.accentBlue);
        savedBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        savedBadge.setTypeface(mediumTf);
        savedBadge.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        savedBadge.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        infoCol.addView(savedBadge, matchWrap());

        String ext = DeletedMediaVault.extractSafeExtension(mediaFile.getName());
        String extDisplay = ext.isEmpty() ? "" : (ext.substring(1).toUpperCase(Locale.US) + " \u00B7 ");
        TextView sizeTv = new TextView(activity);
        sizeTv.setText(extDisplay + formatSize(mediaFile.length()));
        sizeTv.setTextColor(p.textSecondary);
        sizeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sizeTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        sizeTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        infoCol.addView(sizeTv, matchWrap());

        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        icLp.setMarginEnd(dp(activity, 10));
        bar.addView(infoCol, icLp);

        TextView openBtn = createActionPill(activity, p, mediumTf,
                Translator.get(Keys.DeletedOpenMedia), p.accentBlue, p.accentSoft);
        openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        openBtn.setPadding(dp(activity, 14), dp(activity, 6), dp(activity, 14), dp(activity, 6));
        openBtn.setOnClickListener(v -> MessageStorage.getStorage().post(() -> {
            final DeletedMediaVault.ExportResult res = DeletedMediaVault.exportToDownloads(activity, mediaFile);
            mainHandler.post(() -> {
                if (dismissed.get() || activity.isFinishing()) return;
                if (res == null) {
                    UiBottomSheet.showToast(toastView, mainHandler, hideToast, Translator.get(Keys.DeletedExportFailed));
                    return;
                }
                if (res.contentUri != null) {
                    try {
                        Intent viewIntent = new Intent(Intent.ACTION_VIEW);
                        viewIntent.setDataAndType(res.contentUri, res.mimeType);
                        viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        activity.startActivity(viewIntent);
                        return;
                    } catch (Throwable ignored) {}
                }
                UiBottomSheet.showToast(toastView, mainHandler, hideToast,
                        String.format(Locale.getDefault(), Translator.get(Keys.DeletedMediaSavedTo), res.displayTarget));
            });
        }));
        bar.addView(openBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 36)));

        card.addView(bar, matchWrap());
        return card;
    }

    private static void releasePlayerSafe(MediaPlayer[] holder) {
        if (holder == null || holder[0] == null) return;
        MediaPlayer mp = holder[0];
        holder[0] = null;
        try {
            if (mp.isPlaying()) mp.stop();
        } catch (Throwable ignored) {}
        try {
            mp.release();
        } catch (Throwable ignored) {}
    }

    private static String formatAudioMs(int ms) {
        int totalSec = Math.max(0, ms / 1000);
        int mins = totalSec / 60;
        int secs = totalSec % 60;
        return String.format(Locale.US, "%d:%02d", mins, secs);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private static void addMetaRow(
            Activity activity,
            LinearLayout card,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String label,
            String value,
            int valueColorOverride,
            boolean addDivider) {
        if (addDivider) {
            card.addView(createDivider(activity, p));
        }
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(activity, 16), dp(activity, 11), dp(activity, 16), dp(activity, 11));

        TextView labelTv = new TextView(activity);
        labelTv.setText(label);
        labelTv.setTextColor(p.textSecondary);
        labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        labelTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        labelTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lLp.setMarginEnd(dp(activity, 12));
        row.addView(labelTv, lLp);

        TextView valTv = new TextView(activity);
        valTv.setText(value);
        valTv.setTextColor(valueColorOverride != 0 ? valueColorOverride : p.textPrimary);
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        valTv.setTypeface(mediumTf);
        valTv.setGravity(rtl ? Gravity.LEFT : Gravity.RIGHT);
        valTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        valTv.setMaxLines(2);
        valTv.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(valTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(row, matchWrap());
    }

    private static TextView createActionPill(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String text,
            int textColor,
            int bgColor) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        btn.setTypeface(mediumTf);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(activity, 14), 0, dp(activity, 14), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(activity, 14));
        btn.setBackground(bg);
        btn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 14)));
        UiDesign.attachPressScale(btn);
        return btn;
    }

    private static View createDivider(Activity activity, UiDesign.Palette p) {
        View div = new View(activity);
        div.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 0.75f)));
        lp.leftMargin = dp(activity, 16);
        lp.rightMargin = dp(activity, 16);
        div.setLayoutParams(lp);
        return div;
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

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
