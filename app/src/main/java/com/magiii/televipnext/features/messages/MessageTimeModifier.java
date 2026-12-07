package com.magiii.televipnext.features.messages;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.vault.VaultDatabase;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.virtuals.ui.Cells.ChatMessageCell;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.magiii.televipnext.xposed.ReflectHelper;

public class MessageTimeModifier {

    public static boolean loaded;
    private static boolean formatterHooked;
    private static boolean pendingRefreshHooked;
    private static final ThreadLocal<Boolean> IN_FORMATTER_HOOK = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IN_PENDING_REBIND = new ThreadLocal<>();
    private static final Map<Object, PendingBind> PENDING_ID_CELLS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, PendingBind> ACTIVE_CELLS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile Handler cachedMainHandler;
    private static Method cachedGetMessageObjectMethod;
    private static Field cachedCurrentMsgObjField;
    private static Field cachedForceUpdateField;
    private static volatile boolean forceUpdateFieldSearched;

    private static final class PendingBind {
        final Method setMsgMethod;
        final Object msgObj;
        final Object[] args;

        PendingBind(Method setMsgMethod, Object msgObj, Object[] args) {
            this.setMsgMethod = setMsgMethod;
            this.msgObj = msgObj;
            this.args = args;
        }
    }

    public static boolean isSecondsEnabled() {
        return ConfigManager.showTimeSeconds != null
                && ConfigManager.showTimeSeconds.isEnable();
    }

    public static void init() {
        if (!loaded) {
            loaded = true;
            try {
                Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL);
                Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT);
                if (cellCls != null && msgObjCls != null) {
                    HMethod.hookMethod(
                            cellCls,
                            Obfuscate.getMethodName("ChatMessageCell", "measureTime"),
                            ArgsResolver.merge("measureTime", new Class[]{msgObjCls},
                                    new BaseMethodHook() {
                                        @Override
                                        protected void afterMethod(MethodHookParam param) {
                                            try {
                                                apply(param.thisObject, param.args[0]);
                                            } catch (Throwable e) {
                                                Logger.e(e);
                                            }
                                        }
                                    }));
                    initPendingIdRefreshHooks(cellCls, msgObjCls);
                    DeletedBubbleHighlighter.init();
                }
            } catch (Throwable e) {
                Logger.e(e);
            }
        }

        if (!formatterHooked && isSecondsEnabled()) {
            initFormatterHook();
        }
    }

    /**
     * Tracks ChatMessageCells bound with temporary negative/zero local IDs while sending,
     * and triggers a clean cell rebind as soon as the server assigns a positive message ID
     * (covering cases where Telegram only invalidates the check icon without re-calling measureTime).
     */
    private static void initPendingIdRefreshHooks(Class<?> cellCls, Class<?> msgObjCls) {
        if (pendingRefreshHooked) return;
        pendingRefreshHooked = true;
        try {
            String getMsgName = Obfuscate.getMethodName("ChatMessageCell", "getMessageObject");
            Method getMsg = ReflectHelper.findMethodInHierarchy(cellCls, getMsgName);
            if (getMsg == null && !"getMessageObject".equals(getMsgName)) {
                getMsg = ReflectHelper.findMethodInHierarchy(cellCls, "getMessageObject");
            }
            if (getMsg != null) {
                getMsg.setAccessible(true);
                cachedGetMessageObjectMethod = getMsg;
            }

            List<Method> publicSetMsg = new ArrayList<>();
            List<Method> anySetMsg = new ArrayList<>();
            for (Method m : cellCls.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
                Class<?>[] pts = m.getParameterTypes();
                if ((pts.length == 5 || pts.length == 6)
                        && pts[0] == msgObjCls
                        && pts[2] == boolean.class
                        && pts[3] == boolean.class
                        && pts[4] == boolean.class
                        && (pts.length == 5 || pts[5] == boolean.class)) {
                    m.setAccessible(true);
                    anySetMsg.add(m);
                    if (Modifier.isPublic(m.getModifiers())) {
                        publicSetMsg.add(m);
                    }
                }
            }

            List<Method> targets = !publicSetMsg.isEmpty() ? publicSetMsg : anySetMsg;
            if (targets.isEmpty()) return;

            for (final Method target : targets) {
                HMethod.hookMethod(target, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (Boolean.TRUE.equals(IN_PENDING_REBIND.get())) return;
                        Object cell = param.thisObject;
                        if (cell == null || param.args == null || param.args.length < 5) return;
                        Object msgObj = param.args[0];
                        boolean showId = ConfigManager.showMessageId != null
                                && ConfigManager.showMessageId.isEnable();
                        boolean trackActive = ConfigManager.isShowDeletedAnyEnabled();
                        if (msgObj == null) {
                            PENDING_ID_CELLS.remove(cell);
                            ACTIVE_CELLS.remove(cell);
                            return;
                        }
                        try {
                            TLRPC.Message owner = new MessageObject(msgObj).getMessageOwner();
                            if (owner.get_Message() == null) {
                                PENDING_ID_CELLS.remove(cell);
                                ACTIVE_CELLS.remove(cell);
                                return;
                            }
                            boolean hasDeleted = (owner.getFlags() & ShowDeletedMessages.FLAG_DELETED) != 0;
                            int msgId = owner.getId();
                            Object[] snapshot = null;
                            if (trackActive || hasDeleted) {
                                snapshot = param.args.clone();
                                if (snapshot.length >= 6 && snapshot[5] instanceof Boolean) {
                                    snapshot[5] = Boolean.FALSE;
                                }
                                ACTIVE_CELLS.put(cell, new PendingBind(target, msgObj, snapshot));
                            } else {
                                ACTIVE_CELLS.remove(cell);
                            }
                            if (showId && isPendingMessageId(true, msgId, hasDeleted)) {
                                if (snapshot == null) {
                                    snapshot = param.args.clone();
                                    if (snapshot.length >= 6 && snapshot[5] instanceof Boolean) {
                                        snapshot[5] = Boolean.FALSE;
                                    }
                                }
                                PENDING_ID_CELLS.put(cell, new PendingBind(target, msgObj, snapshot));
                            } else {
                                PENDING_ID_CELLS.remove(cell);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }

            Method onDrawMethod = ReflectHelper.findMethodExactIfExists(cellCls, "onDraw", Canvas.class);
            if (onDrawMethod != null) {
                HMethod.hookMethod(onDrawMethod, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (PENDING_ID_CELLS.isEmpty()) return;
                        Object cell = param.thisObject;
                        if (!(cell instanceof View)) return;
                        PendingBind pb = PENDING_ID_CELLS.get(cell);
                        if (pb == null) return;
                        checkPendingCellIdConfirmed((View) cell, pb);
                    }
                });
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void checkPendingCellIdConfirmed(View cellView, PendingBind pb) {
        try {
            Object curMsg = readCurrentMessageObject(cellView);
            if (curMsg != null && curMsg != pb.msgObj) {
                PENDING_ID_CELLS.remove(cellView);
                return;
            }
            Object targetMsg = curMsg != null ? curMsg : pb.msgObj;
            TLRPC.Message owner = new MessageObject(targetMsg).getMessageOwner();
            if (owner.get_Message() == null) {
                PENDING_ID_CELLS.remove(cellView);
                return;
            }
            int curId = owner.getId();
            if (curId > 0) {
                PENDING_ID_CELLS.remove(cellView);
                cellView.post(() -> rebindCellForConfirmedId(cellView, pb));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void rebindCellForConfirmedId(View cellView, PendingBind pb) {
        if (!cellView.isAttachedToWindow()) return;
        try {
            Object curMsg = readCurrentMessageObject(cellView);
            if (curMsg != null && curMsg != pb.msgObj) {
                return;
            }
            TLRPC.Message owner = new MessageObject(pb.msgObj).getMessageOwner();
            if (owner.get_Message() == null || owner.getId() <= 0) {
                return;
            }
            rebindCellInternal(cellView, pb);
        } catch (Throwable ignored) {
        }
    }

    private static void rebindCellInternal(View cellView, PendingBind pb) {
        if (cellView == null || pb == null || !cellView.isAttachedToWindow()) return;
        IN_PENDING_REBIND.set(Boolean.TRUE);
        Field clearedField = null;
        Field forceUpdateField = resolveForceUpdateField(pb.msgObj.getClass());
        boolean setForceUpdate = false;
        try {
            if (forceUpdateField != null) {
                forceUpdateField.setBoolean(pb.msgObj, true);
                setForceUpdate = true;
            } else {
                Field curField = resolveCurrentMessageObjectField(cellView, pb.msgObj);
                if (curField != null && curField.get(cellView) == pb.msgObj) {
                    curField.set(cellView, null);
                    clearedField = curField;
                }
            }
            pb.setMsgMethod.invoke(cellView, pb.args);
            cellView.requestLayout();
            cellView.invalidate();
            if (cellView.getParent() instanceof View) {
                ((View) cellView.getParent()).invalidate();
            }
        } catch (Throwable t) {
            if (clearedField != null) {
                try {
                    if (clearedField.get(cellView) == null) {
                        clearedField.set(cellView, pb.msgObj);
                    }
                } catch (Throwable ignored) {
                }
            }
            if (setForceUpdate) {
                try {
                    forceUpdateField.setBoolean(pb.msgObj, false);
                } catch (Throwable ignored) {
                }
            }
        } finally {
            IN_PENDING_REBIND.remove();
        }
    }

    private static void postOnMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
            return;
        }
        Handler h = cachedMainHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            cachedMainHandler = h;
        }
        h.post(r);
    }

    /**
     * Immediately updates any visible attached {@code ChatMessageCell}s whose message IDs were just
     * deleted on {@code account} so the deleted badge appears live without scrolling or re-entering.
     */
    public static void refreshVisibleDeletedMessages(final int account, final long dialogId, Collection<Integer> msgIds) {
        if (msgIds == null || msgIds.isEmpty() || ACTIVE_CELLS.isEmpty()) return;
        final Set<Integer> targetIds = new HashSet<>(msgIds);
        postOnMain(() -> {
            if (account >= 0) {
                try {
                    if (account != UserConfig.getSelectedAccount()) return;
                } catch (Throwable ignored) {}
            }
            List<Map.Entry<Object, PendingBind>> snapshot;
            synchronized (ACTIVE_CELLS) {
                if (ACTIVE_CELLS.isEmpty()) return;
                snapshot = new ArrayList<>(ACTIVE_CELLS.entrySet());
            }
            for (Map.Entry<Object, PendingBind> entry : snapshot) {
                Object cellObj = entry.getKey();
                PendingBind pb = entry.getValue();
                if (!(cellObj instanceof View) || pb == null) continue;
                View cellView = (View) cellObj;
                if (!cellView.isAttachedToWindow()) continue;
                try {
                    Object curMsg = readCurrentMessageObject(cellView);
                    if (curMsg != null && curMsg != pb.msgObj) continue;
                    MessageObject mo = new MessageObject(pb.msgObj);
                    TLRPC.Message owner = mo.getMessageOwner();
                    if (owner == null || owner.get_Message() == null) continue;
                    int mid = owner.getId();
                    if (!targetIds.contains(mid)) continue;
                    long cellChannelId = ShowDeletedMessages.resolveChannelId(owner.get_Message());
                    if (dialogId == 0L) {
                        // Non-channel delete (private / basic group): never mutate channel/supergroup cells
                        if (cellChannelId > 0L) continue;
                    } else {
                        long cellDid = 0L;
                        try { cellDid = mo.getDialogId(); } catch (Throwable ignored) {}
                        if (cellDid != 0L) {
                            if (cellDid != dialogId) continue;
                        } else if (dialogId < 0L && cellChannelId != -dialogId) {
                            continue;
                        }
                    }
                    owner.setFlags(owner.getFlags() | ShowDeletedMessages.FLAG_DELETED);
                    rebindCellInternal(cellView, pb);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /**
     * Re-measures all currently visible deleted message bubbles (e.g. after changing badge style or color).
     */
    public static void refreshAllVisibleDeletedCells() {
        if (ACTIVE_CELLS.isEmpty()) return;
        postOnMain(() -> {
            List<Map.Entry<Object, PendingBind>> snapshot;
            synchronized (ACTIVE_CELLS) {
                if (ACTIVE_CELLS.isEmpty()) return;
                snapshot = new ArrayList<>(ACTIVE_CELLS.entrySet());
            }
            for (Map.Entry<Object, PendingBind> entry : snapshot) {
                Object cellObj = entry.getKey();
                PendingBind pb = entry.getValue();
                if (!(cellObj instanceof View) || pb == null) continue;
                View cellView = (View) cellObj;
                if (!cellView.isAttachedToWindow()) continue;
                try {
                    Object curMsg = readCurrentMessageObject(cellView);
                    if (curMsg != null && curMsg != pb.msgObj) continue;
                    TLRPC.Message owner = new MessageObject(pb.msgObj).getMessageOwner();
                    if (owner == null || owner.get_Message() == null) continue;
                    if ((owner.getFlags() & ShowDeletedMessages.FLAG_DELETED) != 0) {
                        rebindCellInternal(cellView, pb);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static Field resolveForceUpdateField(Class<?> msgObjCls) {
        if (!forceUpdateFieldSearched && msgObjCls != null) {
            forceUpdateFieldSearched = true;
            Field f = ReflectHelper.findFieldIfExists(msgObjCls, "forceUpdate");
            if (f != null && f.getType() == boolean.class && !Modifier.isStatic(f.getModifiers())) {
                f.setAccessible(true);
                cachedForceUpdateField = f;
            }
        }
        return cachedForceUpdateField;
    }

    private static Field resolveCurrentMessageObjectField(Object cellView, Object expectedMsgObj) {
        Field cached = cachedCurrentMsgObjField;
        if (cached != null) return cached;
        if (cellView == null || expectedMsgObj == null) return null;
        Class<?> cellCls = cellView.getClass();
        Class<?> msgObjCls = expectedMsgObj.getClass();

        String mapped = Obfuscate.getFieldName("ChatMessageCell", "currentMessageObject");
        Field direct = ReflectHelper.findFieldIfExists(cellCls, mapped);
        if (direct == null && !"currentMessageObject".equals(mapped)) {
            direct = ReflectHelper.findFieldIfExists(cellCls, "currentMessageObject");
        }
        if (direct != null && !Modifier.isStatic(direct.getModifiers())
                && direct.getType().isAssignableFrom(msgObjCls)) {
            direct.setAccessible(true);
            cachedCurrentMsgObjField = direct;
            return direct;
        }

        Field match = null;
        int matchCount = 0;
        for (Class<?> c = cellCls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !f.getType().isAssignableFrom(msgObjCls)) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    if (f.get(cellView) == expectedMsgObj) {
                        match = f;
                        matchCount++;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (matchCount == 1 && match != null) {
            cachedCurrentMsgObjField = match;
            return match;
        }
        return null;
    }

    private static Object readCurrentMessageObject(Object cell) {
        Method m = cachedGetMessageObjectMethod;
        if (m == null || cell == null) return null;
        try {
            return m.invoke(cell);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean shouldDisplayMessageId(boolean showIdEnabled, int messageId, boolean hasDeletedFlag) {
        return showIdEnabled && !hasDeletedFlag && messageId > 0;
    }

    static boolean isPendingMessageId(boolean showIdEnabled, int messageId, boolean hasDeletedFlag) {
        return showIdEnabled && !hasDeletedFlag && messageId <= 0;
    }

    /**
     * Hooks LocaleController.getFormatterDay() so Telegram renders timestamps with seconds across the app.
     */
    private static void initFormatterHook() {
        if (formatterHooked) return;
        try {
            Class<?> localeCls = ClassLoad.getClass(ClassNames.LOCALE_CONTROLLER, Utils.classLoader, false);
            if (localeCls == null) return;

            String dayName = resolveLocaleMethod(localeCls, "getFormatterDay", false);
            String daySecName = resolveLocaleMethod(localeCls, "getFormatterDayWithSeconds", true);
            if (dayName == null || daySecName == null || dayName.equals(daySecName)) {
                return;
            }

            final String targetSecMethod = daySecName;
            formatterHooked = true;
            HMethod.hookMethod(localeCls, dayName, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!isSecondsEnabled() || Boolean.TRUE.equals(IN_FORMATTER_HOOK.get())) {
                        return;
                    }
                    IN_FORMATTER_HOOK.set(Boolean.TRUE);
                    try {
                        Object secFmt = ReflectHelper.callMethod(param.thisObject, targetSecMethod);
                        if (secFmt != null) {
                            param.setResult(secFmt);
                        }
                    } catch (Throwable t) {
                        Logger.e(t);
                    } finally {
                        IN_FORMATTER_HOOK.remove();
                    }
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static String resolveLocaleMethod(Class<?> localeCls, String mappingKey, boolean withSeconds) {
        String mapped = Obfuscate.getMethodName("LocaleController", mappingKey);
        if (mapped != null && ReflectHelper.findMethodExactIfExists(localeCls, mapped) != null) {
            return mapped;
        }
        try {
            String getInstName = Obfuscate.getMethodName("LocaleController", "getInstance");
            Object instance = null;
            if (getInstName != null && ReflectHelper.findMethodExactIfExists(localeCls, getInstName) != null) {
                instance = ReflectHelper.callStaticMethod(localeCls, getInstName);
            }
            if (instance == null) return null;

            for (Method m : localeCls.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getParameterTypes().length != 0) continue;
                String fastDateFmtName = Obfuscate.getClassName(ClassNames.FAST_DATE_FORMAT);
                if (!fastDateFmtName.equals(m.getReturnType().getName())) continue;
                m.setAccessible(true);
                Object fmt = m.invoke(instance);
                if (fmt == null) continue;
                String pattern = (String) ReflectHelper.callMethod(fmt, "getPattern");
                if (pattern == null || !pattern.contains("mm")) continue;
                if (pattern.indexOf('d') >= 0 || pattern.indexOf('M') >= 0
                        || pattern.indexOf('y') >= 0 || pattern.indexOf('E') >= 0) {
                    continue;
                }
                boolean hasSec = pattern.contains("ss");
                if (hasSec == withSeconds) {
                    return m.getName();
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void apply(Object cellObject, Object messageObject)
    {
        boolean id =
                ConfigManager.showMessageId != null &&
                        ConfigManager.showMessageId.isEnable();
        boolean showSeconds = isSecondsEnabled();

        try {
            MessageObject msg = new MessageObject(messageObject);

            TLRPC.Message message = msg.getMessageOwner();

            if (message.get_Message() == null)
                return;

            boolean hasDeletedFlag = (message.getFlags() & ShowDeletedMessages.FLAG_DELETED) != 0;
            if (!id && !hasDeletedFlag && !showSeconds)
                return;

            if (showSeconds) {
                int date = message.getDate();
                if (date > 0 && date < 0x7ffffff0) {
                    appendSecondsToTime(cellObject, ((date % 60) + 60) % 60);
                }
            }

            int msgId = message.getId();

            if (shouldDisplayMessageId(id, msgId, hasDeletedFlag)) {
                PENDING_ID_CELLS.remove(cellObject);
                prependTimeSpannable(cellObject, new SpannableStringBuilder("ID " + msgId));
            } else if (hasDeletedFlag) {
                DeletedMessagesConfig.Snapshot cfg = DeletedMessagesConfig.load();
                long dialogId = 0L;
                try {
                    dialogId = msg.getDialogId();
                } catch (Throwable ignored) {}
                boolean isChannel = ShowDeletedMessages.resolveChannelId(message.get_Message()) > 0L;
                int account = UserConfig.getSelectedAccount();
                long deletedAtMs = VaultDatabase.getCachedDeletedAtMs(account, dialogId, msgId, isChannel);
                int badgeColor = DeletedMessagesConfig.resolveBadgeColor(cfg.colorPreset);
                SpannableStringBuilder badge = DeletedBadgeRenderer.buildBadgeSpannable(
                        Translator.get(Keys.Deleted), cfg.badgeParts, deletedAtMs, badgeColor);
                PENDING_ID_CELLS.remove(cellObject);
                prependTimeSpannable(cellObject, badge);
            }

        } catch (Throwable e) {
            Logger.e(e);
        }

    }

    /**
     * Inserts two-digit seconds after the HH:mm portion of the message timestamp and expands time widths.
     */
    private static void appendSecondsToTime(Object object, int seconds) {
        ChatMessageCell cell = new ChatMessageCell(object);
        SpannableStringBuilder time = convertToStringBuilder(cell.getCurrentTimeString());
        if (time == null || time.length() < 4)
            return;

        for (int colonIdx = time.length() - 3; colonIdx >= 1; colonIdx--) {
            if (time.charAt(colonIdx) != ':') continue;
            char base = digitZeroBase(time.charAt(colonIdx - 1));
            if (base == 0) continue;
            if (digitZeroBase(time.charAt(colonIdx + 1)) != base
                    || digitZeroBase(time.charAt(colonIdx + 2)) != base) {
                continue;
            }
            int hourStart = colonIdx - 1;
            if (hourStart > 0 && digitZeroBase(time.charAt(hourStart - 1)) == base) {
                hourStart--;
            }
            if (hourStart > 0 && time.charAt(hourStart - 1) == ':') {
                continue;
            }
            if (colonIdx + 3 < time.length() && time.charAt(colonIdx + 3) == ':') {
                return;
            }
            if (colonIdx + 3 < time.length() && digitZeroBase(time.charAt(colonIdx + 3)) != 0) {
                continue;
            }

            String secStr = new String(new char[]{
                    ':',
                    (char) (base + (seconds / 10)),
                    (char) (base + (seconds % 10))
            });
            time.insert(colonIdx + 3, secStr);
            cell.setCurrentTimeString(time);

            TextPaint paint = Theme.getTextPaint();
            if (paint == null) {
                paint = getFallbackTimePaint(object);
            }
            if (paint != null) {
                int ceil = (int) Math.ceil(paint.measureText(secStr));
                cell.setTimeTextWidth(ceil + cell.getTimeTextWidth());
                cell.setTimeWidth(ceil + cell.getTimeWidth());
            }
            return;
        }
    }

    private static char digitZeroBase(char c) {
        if (c >= '0' && c <= '9') return '0';
        if (c >= '\u0660' && c <= '\u0669') return '\u0660';
        if (c >= '\u06F0' && c <= '\u06F9') return '\u06F0';
        return 0;
    }

    public static SpannableStringBuilder convertToStringBuilder(CharSequence charSequence) {
        if (charSequence != null)
            return charSequence instanceof SpannableStringBuilder ? (SpannableStringBuilder) charSequence : new SpannableStringBuilder(charSequence);
        else
            return null;
    }

    private static void prependTimeSpannable(Object object, SpannableStringBuilder prefix) {
        if (prefix == null || prefix.length() == 0) return;
        ChatMessageCell cell = new ChatMessageCell(object);
        SpannableStringBuilder time = convertToStringBuilder(cell.getCurrentTimeString());

        if (time == null)
            return;

        prefix.append(" ");
        time.insert(0, prefix);

        cell.setCurrentTimeString(time);
        TextPaint paint = Theme.getTextPaint();
        if (paint == null) {
            paint = getFallbackTimePaint(object);
        }

        if (paint != null) {
            int ceil = (int) Math.ceil(DeletedBadgeRenderer.measureWidth(prefix, paint));
            cell.setTimeTextWidth(ceil + cell.getTimeTextWidth());
            cell.setTimeWidth(ceil + cell.getTimeWidth());
        }
    }

    private static TextPaint fallbackTimePaint;

    private static TextPaint getFallbackTimePaint(Object cellObject) {
        if (fallbackTimePaint == null) {
            float density = (cellObject instanceof View)
                    ? ((View) cellObject).getResources().getDisplayMetrics().density
                    : Resources.getSystem().getDisplayMetrics().density;
            TextPaint tp = new TextPaint();
            tp.setTextSize(12f * density);
            fallbackTimePaint = tp;
        }
        return fallbackTimePaint;
    }

}