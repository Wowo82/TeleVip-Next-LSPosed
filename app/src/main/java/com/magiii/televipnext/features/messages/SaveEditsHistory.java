package com.magiii.televipnext.features.messages;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.calendar.ConverterCalendar;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.vault.VaultDatabase;
import com.magiii.televipnext.vault.VaultModels;
import com.magiii.televipnext.virtuals.SQLite.SQLiteCursor;
import com.magiii.televipnext.virtuals.SQLite.SQLiteDatabase;
import com.magiii.televipnext.virtuals.SettingsIconResolver;
import com.magiii.televipnext.virtuals.messenger.DispatchQueue;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.virtuals.messenger.MessagesController;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.NativeByteBuffer;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.virtuals.ui.ChatActivity;
import com.magiii.televipnext.xposed.ReflectHelper;
import com.magiii.televipnext.xposed.XposedCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

public class SaveEditsHistory {

    private static final int OPTION_EDIT_HISTORY = 8353847;

    private static final class PendingEditSnapshot {
        final long dialogId;
        final int msgId;
        final long senderId;
        final String newText;
        final boolean isChannel;

        PendingEditSnapshot(long dialogId, int msgId, long senderId, String newText, boolean isChannel) {
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.senderId = senderId;
            this.newText = newText;
            this.isChannel = isChannel;
        }
    }

    private static final ConcurrentHashMap<String, String> pendingSelfEdits = new ConcurrentHashMap<>();
    private static volatile long lastMenuDialogId = 0L;
    private static volatile int lastMenuMsgId = 0;

    public static boolean isEnable = false;

    public static void init() {
        try {
            if (isEnable) return;
            isEnable = true;

            ShowDeletedMessages.initChatVaultHeaderHook();

            Class<?> chatActivityClass = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY);
            if (chatActivityClass != null) {
                String fillMenuMethod = Obfuscate.getMethodName("ChatActivity", "fillMessageMenu");
                XposedCompat.hookAllMethods(chatActivityClass, fillMenuMethod, new BaseMethodHook() {
                    @Override
                    @SuppressWarnings("unchecked")
                    protected void afterMethod(MethodHookParam param) {
                        try {
                            if (ConfigManager.saveEditsHistory == null || !ConfigManager.saveEditsHistory.isEnable()) {
                                return;
                            }
                            Object rawMsgObj = extractSelectedMessageObject(param);
                            if (rawMsgObj == null) return;

                            MessageObject messageObject = new MessageObject(rawMsgObj);
                            TLRPC.Message message = messageObject.getMessageOwner();
                            if (message == null || message.get_Message() == null) return;

                            int msgId = message.getId();
                            if (msgId <= 0) return;

                            long dialogId = resolveDialogId(message.get_Message());
                            if (dialogId == 0L) return;

                            int account = UserConfig.getSelectedAccount();
                            VaultDatabase db = VaultDatabase.getInstance();
                            if (db == null || !db.hasEditHistoryFast(account, dialogId, msgId)) return;

                            List<ArrayList<?>> allLists = new ArrayList<>();
                            if (param.args != null) {
                                for (Object arg : param.args) {
                                    if (arg instanceof ArrayList) {
                                        allLists.add((ArrayList<?>) arg);
                                    }
                                }
                            }
                            if (allLists.size() < 2) return;

                            ArrayList<CharSequence> items = null;
                            ArrayList<Integer> icons = null;
                            ArrayList<Integer> options = null;

                            List<ArrayList<Integer>> intLists = new ArrayList<>();
                            for (ArrayList<?> list : allLists) {
                                Object first = firstNonNull(list);
                                if (first instanceof CharSequence) {
                                    if (items == null) items = (ArrayList<CharSequence>) list;
                                } else if (first instanceof Integer) {
                                    intLists.add((ArrayList<Integer>) list);
                                }
                            }
                            if (items == null) return;

                            for (ArrayList<Integer> intList : intLists) {
                                if (hasResourceId(intList)) {
                                    icons = intList;
                                } else if (options == null) {
                                    options = intList;
                                }
                            }
                            if (options == null) {
                                for (ArrayList<Integer> intList : intLists) {
                                    if (intList != icons) {
                                        options = intList;
                                        break;
                                    }
                                }
                            }
                            if (options == null || options.contains(OPTION_EDIT_HISTORY)) return;

                            lastMenuDialogId = dialogId;
                            lastMenuMsgId = msgId;

                            items.add(Translator.get(Keys.EditsHistory));
                            options.add(OPTION_EDIT_HISTORY);
                            if (icons != null) {
                                int iconId = resolveHistoryIconResId();
                                if (iconId == 0) {
                                    for (Integer existing : icons) {
                                        if (existing != null && existing >= 0x01000000) {
                                            iconId = existing;
                                            break;
                                        }
                                    }
                                }
                                icons.add(iconId);
                            }
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                });

                String processOptionMethod = Obfuscate.getMethodName("ChatActivity", "processSelectedOption");
                XposedCompat.hookAllMethods(chatActivityClass, processOptionMethod, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            if (ConfigManager.saveEditsHistory == null || !ConfigManager.saveEditsHistory.isEnable()) {
                                return;
                            }
                            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Integer)) {
                                return;
                            }
                            int option = (Integer) param.args[0];
                            if (option != OPTION_EDIT_HISTORY) return;

                            long dialogId = 0L;
                            int msgId = 0;
                            String currentText = null;
                            long currentDateMillis = 0L;

                            try {
                                ChatActivity chatActivity = new ChatActivity(param.thisObject);
                                MessageObject messageObject = chatActivity.getSelectedObject();
                                if (messageObject != null && messageObject.getMessageObject() != null) {
                                    TLRPC.Message message = messageObject.getMessageOwner();
                                    if (message != null && message.get_Message() != null && message.getId() > 0) {
                                        msgId = message.getId();
                                        dialogId = resolveDialogId(message.get_Message());
                                        currentText = getMsgText(message.get_Message());
                                        int editSec = getIntField(message.get_Message(), "edit_date");
                                        if (editSec <= 0) editSec = getMsgDate(message.get_Message());
                                        if (editSec > 0) currentDateMillis = editSec * 1000L;
                                    }
                                }
                            } catch (Throwable ignored) {}

                            if (dialogId == 0L) {
                                dialogId = lastMenuDialogId;
                                msgId = lastMenuMsgId;
                            }
                            if (dialogId == 0L || msgId <= 0) return;

                            param.setResult(null);
                            int account = UserConfig.getSelectedAccount();
                            openEditHistory(Utils.getCurrentActivity(), account, dialogId, msgId,
                                    currentText, currentDateMillis, null);
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                });
            }

            Class<?> mcClass = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER);
            if (mcClass != null) {
                String processUpdatesMethod = Obfuscate.getMethodName("MessagesController", "processUpdateArray");
                XposedCompat.hookAllMethods(mcClass, processUpdatesMethod, new BaseMethodHook() {
                    @Override
                    @SuppressWarnings("unchecked")
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            if (ConfigManager.saveEditsHistory == null || !ConfigManager.saveEditsHistory.isEnable()) {
                                return;
                            }
                            if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof ArrayList)) {
                                return;
                            }
                            ArrayList<Object> updates = (ArrayList<Object>) param.args[0];
                            if (updates == null || updates.isEmpty()) return;

                            MessagesStorage ms = param.thisObject != null
                                    ? new MessagesController(param.thisObject).getMessagesStorage() : null;
                            int account = ms != null ? ms.getCurrentAccount() : UserConfig.getSelectedAccount();
                            for (Object update : updates) {
                                if (update == null) continue;
                                Object rawNewMsg = extractEditUpdateMessage(update);
                                if (rawNewMsg == null) continue;

                                int msgId = getMsgId(rawNewMsg);
                                long dialogId = resolveDialogId(rawNewMsg);
                                String newText = getMsgText(rawNewMsg);
                                long senderId = resolveSenderId(account, rawNewMsg, dialogId);
                                if (msgId > 0 && dialogId != 0L) {
                                    capturePreviousMessageVersion(
                                            account, dialogId, msgId, senderId, newText,
                                            isChannelMessage(rawNewMsg), false);
                                }
                            }
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                });
            }

            Class<?> storageClass = ClassLoad.getClass(ClassNames.MESSAGES_STORAGE);
            if (storageClass != null) {
                String putMessagesMethod = Obfuscate.getMethodName("MessagesStorage", "putMessages");
                XposedCompat.hookAllMethods(storageClass, putMessagesMethod, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            if (ConfigManager.saveEditsHistory == null || !ConfigManager.saveEditsHistory.isEnable()) {
                                return;
                            }
                            if (param.args == null || param.thisObject == null) return;

                            boolean hasEditLoadType = false;
                            Object messagesObj = null;
                            Class<?> tlMsgsClass = ClassLoad.getClass(ClassNames.TL_MESSAGES_MESSAGES, Utils.classLoader, false);
                            for (Object arg : param.args) {
                                if (arg instanceof Integer && ((Integer) arg) == -2) {
                                    hasEditLoadType = true;
                                } else if (arg != null && tlMsgsClass != null && tlMsgsClass.isInstance(arg)) {
                                    messagesObj = arg;
                                }
                            }
                            if (!hasEditLoadType || messagesObj == null) return;

                            ArrayList<Object> msgList = new TLRPC.messages_Messages(messagesObj).getMessages();
                            if (msgList == null || msgList.isEmpty()) return;

                            final MessagesStorage messagesStorage = new MessagesStorage(param.thisObject);
                            final int account = messagesStorage.getCurrentAccount();

                            List<PendingEditSnapshot> snapshots = new ArrayList<>(msgList.size());
                            for (Object rawMsg : msgList) {
                                if (rawMsg == null) continue;
                                int msgId = getMsgId(rawMsg);
                                long dialogId = resolveDialogId(rawMsg);
                                if (msgId <= 0 || dialogId == 0L) continue;
                                snapshots.add(new PendingEditSnapshot(
                                        dialogId, msgId, resolveSenderId(account, rawMsg, dialogId),
                                        getMsgText(rawMsg), isChannelMessage(rawMsg)));
                            }
                            if (snapshots.isEmpty()) return;

                            postStorageTask(messagesStorage, () -> {
                                try {
                                    SQLiteDatabase sqLiteDatabase = messagesStorage.getDatabase();
                                    if (sqLiteDatabase == null) return;
                                    for (PendingEditSnapshot s : snapshots) {
                                        String oldText = readPreviousMessageText(
                                                sqLiteDatabase, s.dialogId, s.msgId, s.isChannel);
                                        if (oldText != null && !oldText.isEmpty() && !oldText.equals(s.newText)) {
                                            persistEditToVault(account, s.dialogId, s.msgId, s.senderId,
                                                    oldText, s.newText, s.isChannel);
                                        }
                                    }
                                } catch (Throwable t) {
                                    Logger.e(t);
                                }
                            });
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                });
            }

            Class<?> smhClass = ClassLoad.getClass(ClassNames.SEND_MESSAGES_HELPER, Utils.classLoader, false);
            if (smhClass != null) {
                String sendParamsName = Obfuscate.getMethodName("SendMessagesHelper", "sendMessageParams");
                if (sendParamsName == null || "sendMessageParams".equals(sendParamsName)) {
                    sendParamsName = "sendMessage";
                }
                XposedCompat.hookAllMethods(smhClass, sendParamsName, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            if (ConfigManager.saveEditsHistory == null || !ConfigManager.saveEditsHistory.isEnable()) {
                                return;
                            }
                            if (param.args == null || param.args.length != 1 || param.args[0] == null) {
                                return;
                            }
                            Class<?> paramsCls = ClassLoad.getClass(ClassNames.SEND_MESSAGE_PARAMS, Utils.classLoader, false);
                            if (paramsCls == null || !paramsCls.isInstance(param.args[0])) {
                                return;
                            }
                            Object params = param.args[0];
                            Object editingMsgObj = getField(params, Obfuscate.getFieldName("SendMessageParams", "editingMessageObject"));
                            if (editingMsgObj == null) return;

                            TLRPC.Message owner = new MessageObject(editingMsgObj).getMessageOwner();
                            if (owner == null || owner.get_Message() == null) return;

                            Object rawOwner = owner.get_Message();
                            int msgId = owner.getId();
                            long dialogId = resolveDialogId(rawOwner);
                            String oldText = getMsgText(rawOwner);
                            String newText = getStringField(params, Obfuscate.getFieldName("SendMessageParams", "message"));
                            if (newText == null) {
                                newText = getStringField(params, Obfuscate.getFieldName("SendMessageParams", "caption"));
                            }

                            if (msgId > 0 && dialogId != 0L && oldText != null && !oldText.isEmpty() && !oldText.equals(newText)) {
                                int account = UserConfig.getSelectedAccount();
                                long senderId = resolveSenderId(account, rawOwner, dialogId);
                                persistEditToVault(account, dialogId, msgId, senderId,
                                        oldText, newText, isChannelMessage(rawOwner));
                            }
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                });

                String editMsgName = Obfuscate.getMethodName("SendMessagesHelper", "editMessage");
                if (TextUtils.isEmpty(editMsgName)) {
                    editMsgName = "editMessage";
                }
                XposedCompat.hookAllMethods(smhClass, editMsgName, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            if (ConfigManager.saveEditsHistory == null || !ConfigManager.saveEditsHistory.isEnable()) {
                                return;
                            }
                            if (param.args == null || param.args.length == 0 || param.args[0] == null) {
                                return;
                            }
                            Class<?> moCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
                            if (moCls != null && !moCls.isInstance(param.args[0])) {
                                return;
                            }
                            TLRPC.Message owner = new MessageObject(param.args[0]).getMessageOwner();
                            if (owner == null || owner.get_Message() == null) return;

                            Object rawOwner = owner.get_Message();
                            int msgId = owner.getId();
                            long dialogId = resolveDialogId(rawOwner);
                            if (msgId <= 0 || dialogId == 0L) return;

                            int account = UserConfig.getSelectedAccount();
                            boolean isChannel = isChannelMessage(rawOwner);
                            String ownerTextBefore = getMsgText(rawOwner);

                            param.setObjectExtra("editAccount", account);
                            param.setObjectExtra("editDialogId", dialogId);
                            param.setObjectExtra("editMsgId", msgId);
                            param.setObjectExtra("editRawOwner", rawOwner);
                            param.setObjectExtra("editIsChannel", isChannel);
                            param.setObjectExtra("editPreOwnerText", ownerTextBefore);

                            final MessagesStorage ms = MessagesStorage.getInstance(account);
                            if (ms != null) {
                                postStorageTask(ms, () -> {
                                    try {
                                        SQLiteDatabase db = ms.getDatabase();
                                        String preDb = db != null ? readPreviousMessageText(db, dialogId, msgId, isChannel) : null;
                                        String best = !TextUtils.isEmpty(preDb) ? preDb : ownerTextBefore;
                                        if (!TextUtils.isEmpty(best)) {
                                            if (pendingSelfEdits.size() > 64) {
                                                pendingSelfEdits.clear();
                                            }
                                            pendingSelfEdits.put(account + ":" + dialogId + ":" + msgId, best);
                                        }
                                    } catch (Throwable t) {
                                        Logger.e(t);
                                    }
                                });
                            } else if (!TextUtils.isEmpty(ownerTextBefore)) {
                                if (pendingSelfEdits.size() > 64) {
                                    pendingSelfEdits.clear();
                                }
                                pendingSelfEdits.put(account + ":" + dialogId + ":" + msgId, ownerTextBefore);
                            }
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }

                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        try {
                            if (ConfigManager.saveEditsHistory == null || !ConfigManager.saveEditsHistory.isEnable()) {
                                return;
                            }
                            Object accObj = param.getObjectExtra("editAccount");
                            Object didObj = param.getObjectExtra("editDialogId");
                            Object midObj = param.getObjectExtra("editMsgId");
                            Object rawOwner = param.getObjectExtra("editRawOwner");
                            if (!(didObj instanceof Long) || !(midObj instanceof Integer) || rawOwner == null) {
                                return;
                            }
                            int account = accObj instanceof Integer ? (Integer) accObj : UserConfig.getSelectedAccount();
                            long dialogId = (Long) didObj;
                            int msgId = (Integer) midObj;
                            boolean isChannel = Boolean.TRUE.equals(param.getObjectExtra("editIsChannel"));
                            String preOwnerText = param.getObjectExtra("editPreOwnerText") instanceof String
                                    ? (String) param.getObjectExtra("editPreOwnerText") : null;
                            String ownerTextAfter = getMsgText(rawOwner);
                            long senderId = resolveSenderId(account, rawOwner, dialogId);
                            String key = account + ":" + dialogId + ":" + msgId;

                            MessagesStorage ms = MessagesStorage.getInstance(account);
                            Runnable commitTask = () -> {
                                String captured = pendingSelfEdits.get(key);
                                String oldText = !TextUtils.isEmpty(captured) ? captured : preOwnerText;
                                if (!TextUtils.isEmpty(oldText) && ownerTextAfter != null && !oldText.equals(ownerTextAfter)) {
                                    pendingSelfEdits.remove(key);
                                    persistEditToVault(account, dialogId, msgId, senderId,
                                            oldText, ownerTextAfter, isChannel);
                                }
                            };
                            if (ms != null) {
                                postStorageTask(ms, commitTask);
                            } else {
                                commitTask.run();
                            }
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                });
            }

            Class<?> cmClass = ClassLoad.getClass(ClassNames.CONNECTIONS_MANAGER);
            if (cmClass != null) {
                String sendReqInternal = Obfuscate.getMethodName("ConnectionsManager", "sendRequestInternal");
                XposedCompat.hookAllMethods(cmClass, sendReqInternal, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            if (ConfigManager.saveEditsHistory == null || !ConfigManager.saveEditsHistory.isEnable()) {
                                return;
                            }
                            if (param.args == null || param.args.length == 0 || param.args[0] == null) {
                                return;
                            }
                            Object req = param.args[0];
                            if (ClassLoad.isTlInstance(req, "org.telegram.tgnet.TLRPC$TL_messages_editMessage", "TL_messages_editMessage")) {
                                int msgId = getIntField(req, Obfuscate.getFieldName("TLRPC$TL_messages_editMessage", "id"));
                                String newText = getStringField(req, Obfuscate.getFieldName("TLRPC$TL_messages_editMessage", "message"));
                                Object peer = getMappedObjectField(req, "TLRPC$TL_messages_editMessage", "peer");
                                long dialogId = resolveInputPeerDialogId(peer);
                                boolean isChannel = peer != null && getInputPeerLong(peer, "channel_id") != 0L;
                                if (msgId > 0 && dialogId != 0L) {
                                    int account = UserConfig.getSelectedAccount();
                                    long selfId = resolveClientUserId(account);
                                    capturePreviousMessageVersion(account, dialogId, msgId, selfId, newText, isChannel, true);
                                }
                            }
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                });
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    /**
     * Loads the stored edit timeline from {@link VaultDatabase} on the background storage queue
     * and presents {@link EditHistorySheet} on the main thread (shared by in-chat menu & VaultSheet).
     */
    public static void openEditHistory(
            final Activity activity,
            final int account,
            final long dialogId,
            final int msgId,
            final String liveCurrentText,
            final long liveCurrentDateMillis,
            final Runnable onJump) {
        if (activity == null || activity.isFinishing() || dialogId == 0L || msgId <= 0) return;
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        MessageStorage.getStorage().post(() -> {
            VaultDatabase db = VaultDatabase.getInstance();
            if (db == null) return;
            List<VaultModels.EditedRecord> records = db.getEditVersions(account, dialogId, msgId);
            final List<EditHistorySheet.VersionEntry> entries = buildVersionEntries(
                    records, liveCurrentText, liveCurrentDateMillis);
            if (entries.isEmpty()) return;

            String title = Translator.get(Keys.EditsHistory);
            if (TextUtils.isEmpty(title)) title = "Edits History";
            final String finalTitle = title;

            mainHandler.post(() -> {
                if (activity.isFinishing()) return;
                try {
                    EditHistorySheet.show(activity, finalTitle, msgId, entries, onJump);
                } catch (Throwable t) {
                    Logger.e(t);
                }
            });
        });
    }

    /**
     * Pure-Java timeline builder turning ordered {@link VaultModels.EditedRecord} transitions into
     * chronological {@link EditHistorySheet.VersionEntry} items for display & diffing.
     */
    public static List<EditHistorySheet.VersionEntry> buildVersionEntries(
            List<VaultModels.EditedRecord> records,
            String liveCurrentText,
            long liveCurrentDateMillis) {
        List<EditHistorySheet.VersionEntry> entries = new ArrayList<>();
        if (records == null || records.isEmpty()) {
            if (liveCurrentText != null && !liveCurrentText.isEmpty()) {
                entries.add(new EditHistorySheet.VersionEntry(
                        1, liveCurrentText, formatHistoryDate(liveCurrentDateMillis), true));
            }
            return entries;
        }

        for (int i = 0; i < records.size(); i++) {
            VaultModels.EditedRecord r = records.get(i);
            if (r == null || r.oldText.isEmpty()) continue;
            entries.add(new EditHistorySheet.VersionEntry(
                    entries.size() + 1, r.oldText, formatHistoryDate(r.editedAtMs), false));
        }

        VaultModels.EditedRecord last = records.get(records.size() - 1);
        String resolvedCurrent = (liveCurrentText != null && !liveCurrentText.isEmpty())
                ? liveCurrentText
                : (last != null ? last.currentText : "");
        long resolvedDate = (liveCurrentText != null && !liveCurrentText.isEmpty() && liveCurrentDateMillis > 0L)
                ? liveCurrentDateMillis
                : (last != null ? last.editedAtMs : 0L);

        if (resolvedCurrent != null && !resolvedCurrent.isEmpty()
                && (entries.isEmpty() || !resolvedCurrent.equals(entries.get(entries.size() - 1).text))) {
            entries.add(new EditHistorySheet.VersionEntry(
                    entries.size() + 1, resolvedCurrent, formatHistoryDate(resolvedDate), true));
        }
        return entries;
    }

    public static String formatHistoryDate(long millis) {
        if (millis <= 0L) return "";
        try {
            String formatted = ConverterCalendar.formatDate(millis);
            if (formatted != null && !formatted.trim().isEmpty()) {
                return formatted.trim();
            }
        } catch (Throwable ignored) {}
        boolean seconds = false;
        try {
            seconds = MessageTimeModifier.isSecondsEnabled();
        } catch (Throwable ignored) {}
        String pattern = seconds ? "yyyy-MM-dd HH:mm:ss" : "yyyy-MM-dd HH:mm";
        return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(millis));
    }

    private static void persistEditToVault(
            int account,
            long dialogId,
            int msgId,
            long senderId,
            String oldText,
            String currentText,
            boolean isChannel) {
        VaultDatabase db = VaultDatabase.getInstance();
        if (db == null) return;
        String senderName = MessageStorage.resolvePeerTitleForAccount(account, senderId);
        String dialogTitle = MessageStorage.resolvePeerTitleForAccount(account, dialogId);
        db.recordEditAsync(account, dialogId, msgId, senderId, senderName, dialogTitle,
                oldText, currentText, isChannel);
    }

    private static void capturePreviousMessageVersion(
            int account,
            long dialogId,
            int msgId,
            long senderId,
            String newText,
            boolean isChannel,
            boolean checkPendingFirst) {
        final MessagesStorage messagesStorage;
        try {
            messagesStorage = MessagesStorage.getInstance(account);
        } catch (Throwable t) {
            Logger.e(t);
            return;
        }
        if (messagesStorage == null) return;

        Runnable task = () -> {
            try {
                String oldText = checkPendingFirst ? pendingSelfEdits.remove(account + ":" + dialogId + ":" + msgId) : null;
                if (TextUtils.isEmpty(oldText)) {
                    SQLiteDatabase sqLiteDatabase = messagesStorage.getDatabase();
                    if (sqLiteDatabase == null) return;
                    oldText = readPreviousMessageText(sqLiteDatabase, dialogId, msgId, isChannel);
                }
                if (oldText != null && !oldText.isEmpty() && !oldText.equals(newText)) {
                    persistEditToVault(account, dialogId, msgId, senderId, oldText, newText, isChannel);
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
        };

        postStorageTask(messagesStorage, task);
    }

    private static void postStorageTask(MessagesStorage messagesStorage, Runnable task) {
        try {
            DispatchQueue queue = messagesStorage.getStorageQueue();
            if (queue != null) {
                queue.postRunnable(task);
                return;
            }
        } catch (Throwable ignored) {}

        MessageStorage.getStorage().post(task);
    }

    private static String readPreviousMessageText(SQLiteDatabase sqLiteDatabase, long dialogId, int msgId, boolean isChannel) {
        String text = queryMessageText(sqLiteDatabase,
                String.format(Locale.US, "SELECT data FROM messages_v2 WHERE mid = %d AND uid = %d", msgId, dialogId));
        if (text != null) return text;

        text = queryMessageText(sqLiteDatabase,
                String.format(Locale.US, "SELECT data FROM messages_topics WHERE mid = %d AND uid = %d", msgId, dialogId));
        if (text != null) return text;

        if (!isChannel) {
            text = queryMessageText(sqLiteDatabase,
                    String.format(Locale.US, "SELECT data FROM messages_v2 WHERE mid = %d AND is_channel = 0 LIMIT 1", msgId));
        }
        return text;
    }

    private static String queryMessageText(SQLiteDatabase sqLiteDatabase, String sql) {
        SQLiteCursor cursor = null;
        try {
            cursor = sqLiteDatabase.queryFinalized(sql, new Object[]{});
            if (cursor != null && cursor.next()) {
                NativeByteBuffer data = cursor.byteBufferValue(0);
                if (data != null && data.nativeByteBuffer != null) {
                    try {
                        TLRPC.Message oldMessage = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                        if (oldMessage != null && oldMessage.get_Message() != null) {
                            return getMsgText(oldMessage.get_Message());
                        }
                    } finally {
                        try {
                            data.reuse();
                        } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (cursor != null) {
                try {
                    cursor.dispose();
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static boolean isChannelMessage(Object rawMsg) {
        Object peerId = getMsgPeerId(rawMsg);
        return peerId != null && getPeerLong(peerId, "channel_id") != 0L;
    }

    private static Object extractSelectedMessageObject(BaseMethodHook.MethodHookParam param) {
        if (param.args != null && param.args.length > 0 && param.args[0] != null) {
            Class<?> moClass = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
            if (moClass == null || moClass.isInstance(param.args[0])) {
                return param.args[0];
            }
        }
        try {
            MessageObject selected = new ChatActivity(param.thisObject).getSelectedObject();
            return selected != null ? selected.getMessageObject() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long resolveDialogId(Object rawMsg) {
        if (rawMsg == null) return 0L;
        try {
            long did = MessageObject.getDialogId(new TLRPC.Message(rawMsg));
            if (did != 0L) return did;
        } catch (Throwable ignored) {}

        long did = getLongField(rawMsg, Obfuscate.getFieldName("Message", "dialog_id"));
        if (did != 0L) return did;

        Object peerId = getMsgPeerId(rawMsg);
        if (peerId != null) {
            long cid = getPeerLong(peerId, "channel_id");
            if (cid != 0L) return -cid;
            long gid = getPeerLong(peerId, "chat_id");
            if (gid != 0L) return -gid;
            long uid = getPeerLong(peerId, "user_id");
            if (uid != 0L) return uid;
        }
        return 0L;
    }

    private static long resolveSenderId(int account, Object rawMsg, long dialogId) {
        if (rawMsg != null) {
            try {
                Object fromPeer = getMappedObjectField(rawMsg, "TLRPC$Message", "from_id");
                if (fromPeer != null) {
                    long uid = getPeerLong(fromPeer, "user_id");
                    if (uid != 0L) return uid;
                    long cid = getPeerLong(fromPeer, "channel_id");
                    if (cid != 0L) return -cid;
                    long gid = getPeerLong(fromPeer, "chat_id");
                    if (gid != 0L) return -gid;
                }
            } catch (Throwable ignored) {}
            int flags = getMappedIntField(rawMsg, "TLRPC$Message", "flags");
            if ((flags & 2) != 0) {
                long selfId = resolveClientUserId(account);
                if (selfId != 0L) return selfId;
            }
        }
        return dialogId > 0L ? dialogId : 0L;
    }

    private static long resolveClientUserId(int account) {
        try {
            UserConfig uc = UserConfig.getInstance(account);
            if (uc != null && uc.get_UserConfig() != null) {
                String mName = Obfuscate.getMethodName("UserConfig", "getClientUserId");
                if (mName != null && !"getClientUserId".equals(mName)) {
                    return (long) ReflectHelper.callMethod(uc.get_UserConfig(), mName);
                }
                return uc.getClientUserId();
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static Object firstNonNull(ArrayList<?> list) {
        for (Object item : list) {
            if (item != null) return item;
        }
        return null;
    }

    private static boolean hasResourceId(ArrayList<Integer> list) {
        for (Integer val : list) {
            if (val != null && val >= 0x01000000) {
                return true;
            }
        }
        return false;
    }

    private static int resolveHistoryIconResId() {
        int id = SettingsIconResolver.resolveDrawableId("msg_log", "msg_info", "msg_edit", "msg_settings");
        return id != 0 ? id : SettingsIconResolver.getIconSettings();
    }

    private static Object getField(Object obj, String field) {
        if (obj == null || field == null) return null;
        try {
            return ReflectHelper.getObjectField(obj, field);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getStringField(Object obj, String field) {
        Object val = getField(obj, field);
        return val instanceof String ? (String) val : null;
    }

    private static int getIntField(Object obj, String field) {
        if (obj == null || field == null) return 0;
        try {
            return ReflectHelper.getIntField(obj, field);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static long getLongField(Object obj, String field) {
        if (obj == null || field == null) return 0L;
        try {
            return ReflectHelper.getLongField(obj, field);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static Object extractEditUpdateMessage(Object update) {
        if (ClassLoad.isTlInstance(update, ClassNames.TL_UPDATE_EDIT_MESSAGE, "TL_updateEditMessage")) {
            return getMappedObjectField(update, "TL_update$TL_updateEditMessage", "message");
        }
        if (ClassLoad.isTlInstance(update, ClassNames.TL_UPDATE_EDIT_CHANNEL_MESSAGE, "TL_updateEditChannelMessage")) {
            return getMappedObjectField(update, "TL_update$TL_updateEditChannelMessage", "message");
        }
        return null;
    }

    private static Object getMappedObjectField(Object obj, String owner, String rawName) {
        if (obj == null) return null;
        String mapped = Obfuscate.getFieldName(owner, rawName);
        if (mapped != null && !mapped.equals(rawName)) {
            Object val = getField(obj, mapped);
            if (val != null) return val;
        }
        return getField(obj, rawName);
    }

    private static int getMappedIntField(Object obj, String owner, String rawName) {
        if (obj == null) return 0;
        String mapped = Obfuscate.getFieldName(owner, rawName);
        if (mapped != null && !mapped.equals(rawName)) {
            try {
                if (ReflectHelper.findFieldIfExists(obj.getClass(), mapped) != null) {
                    return ReflectHelper.getIntField(obj, mapped);
                }
            } catch (Throwable ignored) {}
        }
        return getIntField(obj, rawName);
    }

    private static long getMappedLongField(Object obj, String owner, String rawName) {
        if (obj == null) return 0L;
        String mapped = Obfuscate.getFieldName(owner, rawName);
        if (mapped != null && !mapped.equals(rawName)) {
            try {
                if (ReflectHelper.findFieldIfExists(obj.getClass(), mapped) != null) {
                    return ReflectHelper.getLongField(obj, mapped);
                }
            } catch (Throwable ignored) {}
        }
        return getLongField(obj, rawName);
    }

    private static int getMsgId(Object rawMsg) {
        return getMappedIntField(rawMsg, "TLRPC$Message", "id");
    }

    private static String getMsgText(Object rawMsg) {
        Object val = getMappedObjectField(rawMsg, "TLRPC$Message", "message");
        return val instanceof String ? (String) val : null;
    }

    private static int getMsgDate(Object rawMsg) {
        return getMappedIntField(rawMsg, "TLRPC$Message", "date");
    }

    private static Object getMsgPeerId(Object rawMsg) {
        return getMappedObjectField(rawMsg, "TLRPC$Message", "peer_id");
    }

    private static long getPeerLong(Object peer, String rawName) {
        return getMappedLongField(peer, "TLRPC$Peer", rawName);
    }

    private static long getInputPeerLong(Object inputPeer, String rawName) {
        return getMappedLongField(inputPeer, "TLRPC$InputPeer", rawName);
    }

    private static long resolveInputPeerDialogId(Object inputPeer) {
        if (inputPeer == null) return 0L;
        long cid = getInputPeerLong(inputPeer, "channel_id");
        if (cid != 0L) return -cid;
        long gid = getInputPeerLong(inputPeer, "chat_id");
        if (gid != 0L) return -gid;
        long uid = getInputPeerLong(inputPeer, "user_id");
        if (uid != 0L) return uid;
        if (inputPeer.getClass().getSimpleName().contains("Self")) {
            return resolveClientUserId(UserConfig.getSelectedAccount());
        }
        return 0L;
    }
}
