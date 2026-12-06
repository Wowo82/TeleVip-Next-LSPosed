package com.magiii.televipnext.features.messages;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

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

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * In-chat modal bottom sheet displaying complete deletion metadata (chat, sender, ID, sent time,
 * exact deletion time, elapsed delta, media tag, and full archived text) with 1-tap Copy and
 * Delete Locally actions.
 */
public final class DeletedMessageDetailsSheet {

    private static final int DANGER_LIGHT = 0xFFD93025;
    private static final int DANGER_DARK = 0xFFFF6B6B;
    private static final int DANGER_BG_LIGHT = 0x1AD93025;
    private static final int DANGER_BG_DARK = 0x26FF6B6B;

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
                    presentSheetInternal(activity, resolved, channelId, null);
                }
            });
        });
    }

    public static void showEntry(Context ctx, DeletedMessageDatabase.DeletedEntry entry, Runnable onDeleted) {
        if (entry == null) return;
        final Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;
        long chId = (entry.isChannel && entry.dialogId < 0L) ? -entry.dialogId : 0L;
        presentSheetInternal(activity, entry, chId, onDeleted);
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

        return new DeletedMessageDatabase.DeletedEntry(
                account, effDialogId, msgId, effSenderId, senderName, dialogTitle,
                text, media, sentAtSec, deletedAtMs, isChannel, dbEntry != null ? dbEntry.rawData : null);
    }

    private static void presentSheetInternal(
            final Activity activity,
            final DeletedMessageDatabase.DeletedEntry entry,
            final long channelId,
            final Runnable onDeleted) {
        try {
            UiDesign.Palette p = UiDesign.Palette.of(Theme.isLight());
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            boolean rtl = Translator.isRtl();
            Handler mainHandler = new Handler(Looper.getMainLooper());
            Runnable[] hideToast = new Runnable[1];

            String subtitle = !entry.dialogTitle.isEmpty()
                    ? entry.dialogTitle
                    : (entry.dialogId != 0L ? ("ID " + entry.dialogId) : null);
            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.DeletedMessageInfo), subtitle, 0.86f, 640);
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

            // 2. Message Text Card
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

            // 3. Action Buttons Row (Copy + Delete Locally)
            LinearLayout actionsRow = new LinearLayout(activity);
            actionsRow.setOrientation(LinearLayout.HORIZONTAL);
            actionsRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            LinearLayout.LayoutParams actionsLp = matchWrap();
            actionsLp.topMargin = dp(activity, 14);

            final String copyPayload = !entry.messageText.isEmpty() ? entry.messageText : entry.mediaSummary;
            if (!copyPayload.isEmpty()) {
                TextView copyBtn = createActionPill(activity, p, mediumTf, Translator.get(Keys.CopyAction),
                        p.accentBlue, p.accentSoft);
                copyBtn.setOnClickListener(v -> {
                    copyToClipboard(activity, copyPayload);
                    UiBottomSheet.showToast(toastView, mainHandler, hideToast, Translator.get(Keys.FilterCopiedToClipboard));
                });
                LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, dp(activity, 44), 1f);
                copyLp.setMarginEnd(dp(activity, 8));
                actionsRow.addView(copyBtn, copyLp);
            }

            int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;
            int dangerBg = p.light ? DANGER_BG_LIGHT : DANGER_BG_DARK;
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
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(0, dp(activity, 44), 1f);
            actionsRow.addView(deleteBtn, delLp);

            content.addView(actionsRow, actionsLp);

            sheet.dialog.setOnDismissListener(d -> {
                if (hideToast[0] != null) {
                    mainHandler.removeCallbacks(hideToast[0]);
                    hideToast[0] = null;
                }
            });
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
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
