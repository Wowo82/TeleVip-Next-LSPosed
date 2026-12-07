package com.magiii.televipnext.features.filters;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.RequiresApi;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.features.filters.ChatFeedPruner.FeedViewState;
import com.magiii.televipnext.hooks.MessageBubblePipeline;
import com.magiii.televipnext.features.filters.MessageFilterConfig.State;
import com.magiii.televipnext.features.filters.MessageFilterEngine.MatchKind;
import com.magiii.televipnext.features.filters.MessageFilterEngine.MatchResult;
import com.magiii.televipnext.features.filters.MessageFilterEngine.MessageSnapshot;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.settings.ui.MessageFilterSheet;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.ActionBarMenuItem;
import com.magiii.televipnext.virtuals.SettingsIconResolver;
import com.magiii.televipnext.virtuals.ui.ChatActivity;
import com.magiii.televipnext.xposed.ReflectHelper;
import com.magiii.televipnext.xposed.XposedCompat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Installs runtime hooks for Message Filters across:
 * <ol>
 *   <li>{@code ChatMessageCell} (Hide / Compact Tap-to-Reveal Pill / Blur Overlay + Album support)</li>
 *   <li>{@code DialogCell} (Chat List masked last-message preview)</li>
 *   <li>{@code DownloadController} (Block media auto-download for filtered messages)</li>
 *   <li>{@code NotificationsController} (Suppress notifications for filtered messages)</li>
 *   <li>{@code ChatActivity} message context menu ("Filter...") &amp; 3-dot header menu ("Message Filters")</li>
 * </ol>
 */
public final class MessageFilterHooks {

    // Message context menu option ID (arbitrary positive int unused by Telegram)
    private static final int OPTION_FILTER_MESSAGE = 8353901;
    // Signed byte range (-128..-2) required for Telegram 13.4+ R8 ActionBarMenuItem$Item.id
    private static final int ID_CHAT_MENU_FILTERS = -119;

    private static volatile boolean initialized = false;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    // Live weak registries for instant ChatActivity feed & DialogCell refresh when rules change
    private static final Map<Object, FeedViewState<Object>> LIVE_CHAT_ACTIVITIES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<Boolean> IN_FEED_RECONCILE = new ThreadLocal<>();
    private static final Map<View, Boolean> LIVE_DIALOG_CELLS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Class<?>> HOOKED_HEADER_CLICK_CLASSES = Collections.synchronizedSet(new HashSet<>());

    // Temporary in-memory reveal set (keyed by "dialogId:msgId") & fast per-cell evaluation cache
    private static final Set<String> REVEALED_MESSAGE_KEYS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final AtomicInteger REVEAL_EPOCH = new AtomicInteger(0);
    private static final Map<View, CachedCellEval> CELL_EVAL_CACHE = Collections.synchronizedMap(new WeakHashMap<>());

    // Cached reflection handles
    private static volatile Field cachedChatMessagesField;
    private static volatile Field cachedChatAdapterField;
    private static volatile Field cachedChatEndReachedField;
    private static volatile boolean chatFeedFieldsScanned = false;
    private static volatile Method cachedAdapterGetMessages;
    private static volatile Method cachedAdapterNotifyChangedBool;
    private static volatile boolean chatAdapterMethodsScanned = false;
    private static volatile Field cachedGroupField;
    private static volatile Method cachedBgLeftMethod;
    private static volatile Method cachedBgTopMethod;
    private static volatile Method cachedBgRightMethod;
    private static volatile Method cachedBgBottomMethod;
    private static volatile Method cachedSideStartXMethod;
    private static volatile Method cachedSideStartYMethod;
    private static volatile boolean chatCellFieldsScanned = false;
    private static volatile Field cachedDialogCellMsgField;
    private static volatile Method cachedDialogCellBuildLayout;
    private static volatile boolean dialogCellScanned = false;
    private static volatile Field cachedFragmentArgsBundleField;
    private static volatile boolean fragmentArgsScanned = false;

    // Context passed from fillMessageMenu -> processSelectedOption
    private static volatile MessageSnapshot lastMenuSnapshot;
    private static volatile String lastMenuChatTitle;

    // Per-cell touch tracking for clean Tap-to-Reveal & Re-hide without stealing scrolls
    private static final Map<View, float[]> TOUCH_DOWN = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, RectF> COMPACT_BUBBLE_RECTS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, float[]> REHIDE_TOUCH_DOWN = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, RectF> REHIDE_PILL_RECTS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Integer> REHIDE_SYNC_HEIGHT = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, float[]> REHIDE_DRAWN_SIDE = Collections.synchronizedMap(new WeakHashMap<>());

    // Exact native Telegram MessageDrawable Path capture for pixel-perfect Blur bubble clipping
    private static final Map<View, CapturedBubbleShape> CELL_BUBBLE_SHAPES = Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<ActiveBlurSession> ACTIVE_BLUR_SESSION = new ThreadLocal<>();

    private static final class ActiveBlurSession {
        final View cell;
        final Object blurEntry;
        final boolean hadShapeBefore;
        int bgDepth;
        Canvas bgRecCanvas;
        boolean bgRecorded;
        boolean bgDrewShape;
        boolean bgReturnedTrue;

        ActiveBlurSession(View cell, Object blurEntry, boolean hadShapeBefore) {
            this.cell = cell;
            this.blurEntry = blurEntry;
            this.hadShapeBefore = hadShapeBefore;
        }
    }

    // Reusable UI-thread paints, path, and typefaces for Compact Pill, Blur Overlay & Side Eye-Off Button
    private static final Paint PILL_BG_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint PILL_BORDER_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint SCRIM_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint EYE_ICON_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path EYE_PATH = new Path();
    private static final TextPaint TITLE_PAINT = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private static final TextPaint ACTION_PAINT = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private static final Typeface BANNER_TITLE_TF = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface BANNER_ACTION_TF = Typeface.create("sans-serif-medium", Typeface.BOLD);
    private static final RectF TMP_RECT = new RectF();
    private static final RectF TMP_CHIP_RECT = new RectF();
    private static final Rect TMP_SHELL_RECT = new Rect();
    private static final MessageBubblePipeline.NativeShellResult TMP_SHELL_RESULT =
            new MessageBubblePipeline.NativeShellResult();
    private static final float COMPACT_ROW_HEIGHT_DP = 46f;

    // ThreadLocal restore state for DialogCell#buildLayout masking
    private static final class DialogMaskBackup {
        final Object msgObj;
        final List<Field> swappedFields = new ArrayList<>();
        final List<Object> origValues = new ArrayList<>();
        Object tlMessage;
        Field tlMsgField;
        Object origTlMsg;

        DialogMaskBackup(Object msgObj) {
            this.msgObj = msgObj;
        }

        void restore() {
            for (int i = 0; i < swappedFields.size(); i++) {
                try {
                    swappedFields.get(i).set(msgObj, origValues.get(i));
                } catch (Throwable ignored) {}
            }
            if (tlMessage != null && tlMsgField != null) {
                try {
                    tlMsgField.set(tlMessage, origTlMsg);
                } catch (Throwable ignored) {}
            }
        }
    }

    private static final ThreadLocal<DialogMaskBackup> ACTIVE_DIALOG_MASK = new ThreadLocal<>();

    private MessageFilterHooks() {}

    public static void init() {
        if (initialized) return;
        initialized = true;
        try {
            MessageFilterConfig.addListener(MessageFilterHooks::refreshVisibleViews);
            hookChatActivityFeed();
            hookChatMessageCell();
            hookDialogCell();
            hookDownloadController();
            hookNotificationsController();
            hookChatActivityMenus();
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isSuppressedByNative() {
        return ConfigManager.messageFilters != null && ConfigManager.messageFilters.isNativeBuiltIn();
    }

    private static boolean isFeatureEnabled() {
        return !isSuppressedByNative() && MessageFilterConfig.isEnabled();
    }

    private static boolean isRuntimeActive(State st) {
        return st != null && !isSuppressedByNative() && st.hasAnyActiveFilterWork();
    }

    public static boolean hasRevealedMessages() {
        return !REVEALED_MESSAGE_KEYS.isEmpty();
    }

    public static void clearRevealedMessages() {
        REVEALED_MESSAGE_KEYS.clear();
        REVEAL_EPOCH.incrementAndGet();
        refreshVisibleViews();
    }

    /**
     * Immediately refreshes all attached {@code ChatMessageCell} and {@code DialogCell} views
     * (plus parent {@code ChatListView} / {@code ChatActivityFragmentView} containers that draw
     * message bubbles and outbounds buttons in their own {@code dispatchDraw}) on the UI thread.
     */
    public static void refreshVisibleViews() {
        MessageFilterEngine.clearRuntimeCache();
        REVEAL_EPOCH.incrementAndGet();
        CELL_EVAL_CACHE.clear();
        COMPACT_BUBBLE_RECTS.clear();
        REHIDE_PILL_RECTS.clear();
        REHIDE_TOUCH_DOWN.clear();
        REHIDE_SYNC_HEIGHT.clear();
        REHIDE_DRAWN_SIDE.clear();
        CELL_BUBBLE_SHAPES.clear();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BlurRenderNodeHelper.clear();
        }
        MAIN_HANDLER.post(() -> {
            List<Object> chatActivities;
            synchronized (LIVE_CHAT_ACTIVITIES) {
                chatActivities = new ArrayList<>(LIVE_CHAT_ACTIVITIES.keySet());
            }
            for (Object chat : chatActivities) {
                if (chat != null) {
                    FeedViewState<Object> state = getOrCreateFeedState(chat);
                    if (state.didRecDepth == 0) {
                        reconcileChatFeed(chat, state, true, false);
                    }
                }
            }
            List<View> msgViews = MessageBubblePipeline.snapshotLiveCells();
            Set<View> containersToRefresh = new HashSet<>();
            for (View v : msgViews) {
                if (v != null && v.isAttachedToWindow()) {
                    try {
                        v.requestLayout();
                        v.invalidate();
                        if (v.getParent() instanceof View) {
                            View p1 = (View) v.getParent();
                            containersToRefresh.add(p1);
                            if (p1.getParent() instanceof View) {
                                containersToRefresh.add((View) p1.getParent());
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            }
            for (View c : containersToRefresh) {
                try {
                    c.requestLayout();
                    c.invalidate();
                } catch (Throwable ignored) {}
            }
            List<View> dlgViews;
            synchronized (LIVE_DIALOG_CELLS) {
                dlgViews = new ArrayList<>(LIVE_DIALOG_CELLS.keySet());
            }
            Method buildLayout = cachedDialogCellBuildLayout;
            for (View v : dlgViews) {
                if (v != null && v.isAttachedToWindow()) {
                    try {
                        if (buildLayout != null) {
                            buildLayout.invoke(v);
                        }
                        v.invalidate();
                    } catch (Throwable ignored) {}
                }
            }
        });
    }

    // -------------------------------------------------------------------------
    // 0. ChatActivity Feed: True data-level MODE_HIDE shadow-snapshot swap
    // -------------------------------------------------------------------------

    private static void hookChatActivityFeed() {
        Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
        if (chatCls == null) return;
        ensureChatFeedFields(chatCls);
        if (cachedChatMessagesField == null) return;

        Method didRec = ReflectHelper.findMethodInHierarchy(
                chatCls, "didReceivedNotification", int.class, int.class, Object[].class);
        if (didRec == null) return;

        HMethod.hookMethod(didRec, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (Looper.myLooper() != Looper.getMainLooper()) return;
                Object chatActivity = param.thisObject;
                if (chatActivity == null) return;
                onBeforeDidReceivedNotification(chatActivity, extractNotificationArgs(param));
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (Looper.myLooper() != Looper.getMainLooper()) return;
                Object chatActivity = param.thisObject;
                if (chatActivity == null) return;
                onAfterDidReceivedNotification(chatActivity, extractNotificationArgs(param));
            }
        });
    }

    private static Object[] extractNotificationArgs(BaseMethodHook.MethodHookParam param) {
        if (param.args != null && param.args.length >= 3 && param.args[2] instanceof Object[]) {
            return (Object[]) param.args[2];
        }
        return null;
    }

    private static boolean couldMutateMessages(Object[] notifArgs) {
        if (notifArgs == null || notifArgs.length == 0) return false;
        for (int i = 0; i < notifArgs.length; i++) {
            if (notifArgs[i] instanceof List) return true;
        }
        // removeAllMessagesFromDialog / historyCleared: [Long dialogId, Boolean, ...]
        if (notifArgs.length >= 2 && notifArgs[0] instanceof Long && notifArgs[1] instanceof Boolean) {
            return true;
        }
        // messageReceivedByServer / messageSendError: [Integer oldId, Integer newId / Long dialogId, ...]
        if (notifArgs.length >= 2 && notifArgs[0] instanceof Integer
                && (notifArgs[1] instanceof Integer || notifArgs[1] instanceof Long)) {
            return true;
        }
        return false;
    }

    private static FeedViewState<Object> getOrCreateFeedState(Object chatActivity) {
        synchronized (LIVE_CHAT_ACTIVITIES) {
            FeedViewState<Object> state = LIVE_CHAT_ACTIVITIES.get(chatActivity);
            if (state == null) {
                state = new FeedViewState<>();
                LIVE_CHAT_ACTIVITIES.put(chatActivity, state);
            }
            return state;
        }
    }

    private static void onBeforeDidReceivedNotification(Object chatActivity, Object[] notifArgs) {
        if (Boolean.TRUE.equals(IN_FEED_RECONCILE.get())) return;
        FeedViewState<Object> state = getOrCreateFeedState(chatActivity);
        state.didRecDepth++;
        if (state.didRecDepth > 1) return;

        state.swappedForNotification = false;
        if (!state.isPrunedActive() || !couldMutateMessages(notifArgs)) {
            return;
        }

        List<Object> msgs = getChatMessagesList(chatActivity);
        if (msgs == null) return;
        state.swappedForNotification = ChatFeedPruner.prepareForTelegramMutation(msgs, state);
    }

    private static void onAfterDidReceivedNotification(Object chatActivity, Object[] notifArgs) {
        if (Boolean.TRUE.equals(IN_FEED_RECONCILE.get())) return;
        FeedViewState<Object> state;
        synchronized (LIVE_CHAT_ACTIVITIES) {
            state = LIVE_CHAT_ACTIVITIES.get(chatActivity);
        }
        if (state == null) return;

        if (state.didRecDepth > 0) {
            state.didRecDepth--;
        }
        if (state.didRecDepth > 0) return;

        boolean swapped = state.swappedForNotification;
        state.swappedForNotification = false;

        State st = MessageFilterConfig.getState();
        boolean hideActive = isRuntimeActive(st) && st.displayMode == MessageFilterConfig.MODE_HIDE;
        int cfgVer = MessageFilterConfig.getVersion();
        int mode = st != null ? st.displayMode : MessageFilterConfig.MODE_COMPACT;
        int revEpoch = REVEAL_EPOCH.get();
        boolean rulesChanged = (state.lastConfigVersion != cfgVer)
                || (state.lastDisplayMode != mode)
                || (state.lastRevealEpoch != revEpoch);

        // O(1) fast exit when MODE_HIDE is inactive and nothing is pruned or capped
        if (!hideActive && !state.isPrunedActive() && !state.cappedEndReached && !swapped) {
            state.lastConfigVersion = cfgVer;
            state.lastDisplayMode = mode;
            state.lastRevealEpoch = revEpoch;
            return;
        }
        // O(1) fast exit for UI-only notifications that cannot mutate ChatActivity.messages
        if (!swapped && !rulesChanged && !couldMutateMessages(notifArgs)) {
            return;
        }

        reconcileChatFeed(chatActivity, state, false, swapped);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> getChatMessagesList(Object chatActivity) {
        if (chatActivity == null) return null;
        ensureChatFeedFields(chatActivity.getClass());
        Field fMsgs = cachedChatMessagesField;
        if (fMsgs == null) return null;
        try {
            Object obj = fMsgs.get(chatActivity);
            return obj instanceof List ? (List<Object>) obj : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void reconcileChatFeed(
            Object chatActivity, FeedViewState<Object> state, boolean force, boolean rawWasSwappedIn) {
        if (chatActivity == null || state == null || Boolean.TRUE.equals(IN_FEED_RECONCILE.get())) return;
        List<Object> msgs = getChatMessagesList(chatActivity);
        if (msgs == null) return;

        State st = MessageFilterConfig.getState();
        boolean hideActive = isRuntimeActive(st) && st.displayMode == MessageFilterConfig.MODE_HIDE;
        int cfgVer = MessageFilterConfig.getVersion();
        int mode = st != null ? st.displayMode : MessageFilterConfig.MODE_COMPACT;
        int revEpoch = REVEAL_EPOCH.get();
        boolean rulesChanged = force
                || (state.lastConfigVersion != cfgVer)
                || (state.lastDisplayMode != mode)
                || (state.lastRevealEpoch != revEpoch);

        if (!hideActive && !state.isPrunedActive() && !state.cappedEndReached && !rawWasSwappedIn) {
            state.lastConfigVersion = cfgVer;
            state.lastDisplayMode = mode;
            state.lastRevealEpoch = revEpoch;
            return;
        }

        IN_FEED_RECONCILE.set(Boolean.TRUE);
        try {
            TimeZone tz = TimeZone.getDefault();
            ChatFeedPruner.PruneResult result;
            boolean endReachedChanged = false;

            if (hideActive) {
                if (rulesChanged && state.cappedEndReached) {
                    if (setChatEndReached0(chatActivity, false)) {
                        endReachedChanged = true;
                    }
                    state.cappedEndReached = false;
                }

                // Ultra-fast path: notification didn't mutate msgs and rules didn't change
                if (rawWasSwappedIn && !rulesChanged
                        && ChatFeedPruner.restorePrunedViewIfRawUnchanged(msgs, state)) {
                    state.lastConfigVersion = cfgVer;
                    state.lastDisplayMode = mode;
                    state.lastRevealEpoch = revEpoch;
                    return;
                }
                {
                    // Ensure msgs holds the complete unpruned list before building album sibling map
                    boolean hasFullRaw = rawWasSwappedIn;
                    if (!hasFullRaw && state.isPrunedActive()) {
                        hasFullRaw = ChatFeedPruner.prepareForTelegramMutation(msgs, state);
                    }

                    final IdentityHashMap<Object, MessageSnapshotExtractor.FeedItemMeta> metaCache =
                            new IdentityHashMap<>(msgs.size() + 8);
                    Map<Long, List<Object>> albumSiblings = buildAlbumSiblingMap(msgs, metaCache);
                    Map<Long, Boolean> albumDecisionCache = albumSiblings.isEmpty() ? null : new HashMap<>();

                    ChatFeedPruner.ItemInspector<Object> inspector = createFeedInspector(metaCache);
                    ChatFeedPruner.HidePredicate<Object> predicate = item ->
                            shouldHideFeedMessage(item, metaCache, albumSiblings, albumDecisionCache);

                    result = ChatFeedPruner.applyHideView(
                            msgs, state, inspector, predicate, rulesChanged, hasFullRaw,
                            ChatFeedPruner.DEFAULT_MAX_EMPTY_PRUNE_PAGES, tz);

                    if (result.shouldCapEndReached && !state.cappedEndReached) {
                        if (setChatEndReached0(chatActivity, true)) {
                            state.cappedEndReached = true;
                            endReachedChanged = true;
                        }
                    }
                }
            } else {
                IdentityHashMap<Object, MessageSnapshotExtractor.FeedItemMeta> metaCache =
                        new IdentityHashMap<>(msgs.size() + 8);
                result = ChatFeedPruner.restoreFullView(
                        msgs, state, createFeedInspector(metaCache), rawWasSwappedIn);
                if (state.cappedEndReached) {
                    if (setChatEndReached0(chatActivity, false)) {
                        endReachedChanged = true;
                    }
                    state.cappedEndReached = false;
                }
            }

            state.lastConfigVersion = cfgVer;
            state.lastDisplayMode = mode;
            state.lastRevealEpoch = revEpoch;

            if (result.needsAdapterSync || endReachedChanged) {
                syncChatAdapterIfActive(chatActivity, msgs);
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            IN_FEED_RECONCILE.remove();
        }
    }

    private static ChatFeedPruner.ItemInspector<Object> createFeedInspector(
            IdentityHashMap<Object, MessageSnapshotExtractor.FeedItemMeta> metaCache) {
        return new ChatFeedPruner.ItemInspector<Object>() {
            private MessageSnapshotExtractor.FeedItemMeta meta(Object item) {
                MessageSnapshotExtractor.FeedItemMeta m = metaCache.get(item);
                if (m == null) {
                    m = MessageSnapshotExtractor.extractFeedItemMeta(item);
                    metaCache.put(item, m);
                }
                return m;
            }

            @Override
            public ChatFeedPruner.ItemKind getKind(Object item) {
                return meta(item).kind;
            }

            @Override
            public int getMessageId(Object item) {
                return meta(item).messageId;
            }

            @Override
            public int getDateSeconds(Object item) {
                return meta(item).dateSeconds;
            }
        };
    }

    private static void syncChatAdapterIfActive(Object chatActivity, List<Object> msgs) {
        Field fAdap = cachedChatAdapterField;
        if (fAdap == null) return;
        Object adapter;
        try {
            adapter = fAdap.get(chatActivity);
        } catch (Throwable ignored) {
            return;
        }
        if (adapter == null) return;
        ensureChatAdapterMethods(adapter.getClass());
        // Skip notifyDataSetChanged while adapter is frozen (transition) or in Telegram's search filter
        Method mGetMsgs = cachedAdapterGetMessages;
        if (mGetMsgs != null) {
            try {
                Object activeList = mGetMsgs.invoke(adapter);
                if (activeList != null && activeList != msgs) {
                    return;
                }
            } catch (Throwable ignored) {}
        }
        invokeAdapterNotifyDataSetChanged(adapter);
    }

    private static Map<Long, List<Object>> buildAlbumSiblingMap(
            List<Object> fullMsgs,
            IdentityHashMap<Object, MessageSnapshotExtractor.FeedItemMeta> metaCache) {
        Map<Long, List<Object>> albums = Collections.emptyMap();
        for (int i = 0, n = fullMsgs.size(); i < n; i++) {
            Object item = fullMsgs.get(i);
            if (item == null) continue;
            MessageSnapshotExtractor.FeedItemMeta meta = MessageSnapshotExtractor.extractFeedItemMeta(item);
            metaCache.put(item, meta);
            if (meta.kind == ChatFeedPruner.ItemKind.REAL_MESSAGE && meta.groupedId != 0L) {
                if (albums.isEmpty()) albums = new HashMap<>();
                albums.computeIfAbsent(meta.groupedId, k -> new ArrayList<>(4)).add(item);
            }
        }
        return albums;
    }

    private static boolean shouldHideFeedMessage(
            Object rawMsgObj,
            IdentityHashMap<Object, MessageSnapshotExtractor.FeedItemMeta> metaCache,
            Map<Long, List<Object>> albumSiblings,
            Map<Long, Boolean> albumDecisionCache) {
        MessageSnapshotExtractor.FeedItemMeta meta = metaCache.get(rawMsgObj);
        if (meta == null) {
            meta = MessageSnapshotExtractor.extractFeedItemMeta(rawMsgObj);
            metaCache.put(rawMsgObj, meta);
        }
        long gid = meta.groupedId;
        if (gid != 0L && albumDecisionCache != null) {
            Boolean cached = albumDecisionCache.get(gid);
            if (cached != null) return cached;
        }

        List<Object> siblings = (gid != 0L) ? albumSiblings.get(gid) : null;
        MessageSnapshot snap = MessageSnapshotExtractor.fromMessageObjectWithSiblings(rawMsgObj, siblings);
        boolean hide = false;
        if (snap != null && MessageFilterEngine.evaluateCachedForChatView(snap).isMatched()) {
            hide = !isMessageOrAlbumRevealed(snap, siblings);
        }

        if (gid != 0L && albumDecisionCache != null) {
            albumDecisionCache.put(gid, hide);
        }
        return hide;
    }

    private static boolean isMessageOrAlbumRevealed(MessageSnapshot snap, List<Object> siblings) {
        if (REVEALED_MESSAGE_KEYS.isEmpty()) return false;
        if (REVEALED_MESSAGE_KEYS.contains(revealKey(snap.dialogId, snap.messageId))) {
            return true;
        }
        if (siblings != null && siblings.size() > 1) {
            for (int i = 0, n = siblings.size(); i < n; i++) {
                MessageSnapshotExtractor.FeedItemMeta sm =
                        MessageSnapshotExtractor.extractFeedItemMeta(siblings.get(i));
                if (sm.messageId != 0 && REVEALED_MESSAGE_KEYS.contains(revealKey(snap.dialogId, sm.messageId))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void ensureChatFeedFields(Class<?> chatCls) {
        if (chatFeedFieldsScanned || chatCls == null) return;
        chatFeedFieldsScanned = true;
        cachedChatMessagesField = findMappedInstanceField(chatCls, "ChatActivity", "messages", List.class);
        cachedChatAdapterField = findMappedInstanceField(chatCls, "ChatActivity", "chatAdapter", null);
        cachedChatEndReachedField = findMappedInstanceField(chatCls, "ChatActivity", "endReached", boolean[].class);
    }

    private static void ensureChatAdapterMethods(Class<?> adapterCls) {
        if (chatAdapterMethodsScanned || adapterCls == null) return;
        chatAdapterMethodsScanned = true;
        String getMsgsName = Obfuscate.getMethodName("ChatActivityAdapter", "getMessages");
        Method mGet = ReflectHelper.findMethodInHierarchy(adapterCls, getMsgsName);
        if (mGet == null && !"getMessages".equals(getMsgsName)) {
            mGet = ReflectHelper.findMethodInHierarchy(adapterCls, "getMessages");
        }
        if (mGet != null && !Modifier.isStatic(mGet.getModifiers()) && mGet.getParameterTypes().length == 0) {
            mGet.setAccessible(true);
            cachedAdapterGetMessages = mGet;
        }

        String ndscName = Obfuscate.getMethodName("ChatActivityAdapter", "notifyDataSetChangedBool");
        Method mNdsc = ReflectHelper.findMethodInHierarchy(adapterCls, ndscName, boolean.class);
        if (mNdsc == null && !"notifyDataSetChanged".equals(ndscName)) {
            mNdsc = ReflectHelper.findMethodInHierarchy(adapterCls, "notifyDataSetChanged", boolean.class);
        }
        if (mNdsc != null && !Modifier.isStatic(mNdsc.getModifiers())) {
            mNdsc.setAccessible(true);
            cachedAdapterNotifyChangedBool = mNdsc;
        }
    }

    private static Field findMappedInstanceField(
            Class<?> cls, String owner, String name, Class<?> assignableTo) {
        String mapped = Obfuscate.getFieldName(owner, name);
        Field f = ReflectHelper.findFieldIfExists(cls, mapped);
        if (f == null && !name.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, name);
        }
        if (f != null && !Modifier.isStatic(f.getModifiers())
                && (assignableTo == null || assignableTo.isAssignableFrom(f.getType()))) {
            f.setAccessible(true);
            return f;
        }
        return null;
    }

    private static boolean setChatEndReached0(Object chatActivity, boolean value) {
        Field f = cachedChatEndReachedField;
        if (f == null || chatActivity == null) return false;
        try {
            Object arrObj = f.get(chatActivity);
            if (arrObj instanceof boolean[]) {
                boolean[] arr = (boolean[]) arrObj;
                if (arr.length > 0 && arr[0] != value) {
                    arr[0] = value;
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static void invokeAdapterNotifyDataSetChanged(Object adapter) {
        Method m = cachedAdapterNotifyChangedBool;
        if (m == null || adapter == null) return;
        try {
            m.invoke(adapter, Boolean.FALSE);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // 1. ChatMessageCell: Hide / Compact Pill / Blur Overlay via MessageBubblePipeline
    // -------------------------------------------------------------------------

    private static void hookChatMessageCell() {
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return;
        resolveChatCellAccessors(cellCls);

        MessageBubblePipeline.registerRenderInterceptor(new MessageBubblePipeline.CellRenderInterceptor() {
            @Override
            public int onBeforeMeasure(View cell, int widthMeasureSpec, int heightMeasureSpec) {
                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st)) return MessageBubblePipeline.MEASURE_PASSTHROUGH;

                CellFilterDecision dec = evaluateCell(cell);
                if (dec == null || !dec.shouldMask) return MessageBubblePipeline.MEASURE_PASSTHROUGH;

                if (dec.displayMode == MessageFilterConfig.MODE_HIDE) {
                    return 0;
                }
                if (dec.displayMode == MessageFilterConfig.MODE_COMPACT) {
                    return dp(cell.getContext(), COMPACT_ROW_HEIGHT_DP);
                }
                return MessageBubblePipeline.MEASURE_PASSTHROUGH;
            }

            @Override
            public boolean onBeforeDraw(View cell, Canvas[] canvasHolder) {
                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st)) return false;

                CellFilterDecision dec = evaluateCell(cell);
                if (dec == null || !dec.shouldMask) return false;

                if (dec.displayMode == MessageFilterConfig.MODE_HIDE) {
                    clearRehideTracking(cell);
                    return true;
                }
                if (dec.displayMode == MessageFilterConfig.MODE_COMPACT) {
                    clearRehideTracking(cell);
                    Canvas canvas = canvasHolder[0];
                    if (canvas != null) {
                        drawCompactFilteredPill(cell, canvas, dec);
                    }
                    return true;
                }
                if (dec.displayMode == MessageFilterConfig.MODE_BLUR
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Canvas origCanvas = canvasHolder[0];
                    int cw = cell.getWidth();
                    int ch = cell.getHeight();
                    if (origCanvas != null && origCanvas.isHardwareAccelerated() && cw > 0 && ch > 0) {
                        Object rawMsg = getCellMessageObject(cell);
                        CapturedBubbleShape shape = getValidBubbleShape(cell, rawMsg);
                        RectF contentRect = new RectF();
                        if (shape != null) {
                            contentRect.set(shape.bounds);
                        } else {
                            contentRect.set(0f, 0f, cw, ch);
                        }
                        boolean light = isLightThemeSafe();
                        int cfgVer = MessageFilterConfig.getVersion();
                        int surfaceKey = MessageBubblePipeline.computeSurfaceStateKey(cell, rawMsg);
                        Object cachedEntry = BlurRenderNodeHelper.tryGetCachedEntry(
                                cell, rawMsg, cw, ch, contentRect, light, cfgVer, shape != null, surfaceKey);
                        if (cachedEntry != null) {
                            clearRehideTracking(cell);
                            drawBlurFilteredOverlay(cell, origCanvas, cachedEntry, shape, dec.result);
                            return true;
                        }
                        Object blurEntry = BlurRenderNodeHelper.acquireEntry(
                                cell, rawMsg, cw, ch, contentRect, light, cfgVer, shape != null, surfaceKey);
                        Canvas recCanvas = BlurRenderNodeHelper.beginContentRecording(
                                blurEntry, contentRect, dpf(cell.getContext(), 15f));
                        if (recCanvas != null) {
                            ActiveBlurSession session = new ActiveBlurSession(
                                    cell, blurEntry, shape != null);
                            ACTIVE_BLUR_SESSION.set(session);
                            canvasHolder[0] = recCanvas;
                        }
                    }
                }
                return false;
            }

            @Override
            public void onAfterDraw(View cell, Canvas canvas) {
                ActiveBlurSession session = ACTIVE_BLUR_SESSION.get();
                if (session != null && session.cell != cell) {
                    session = null;
                }
                Object blurEntry = session != null ? session.blurEntry : null;
                if (session != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (session.bgDepth > 0) {
                        session.bgDepth = 0;
                        if (session.bgRecCanvas != null) {
                            BlurRenderNodeHelper.endBgRecordingSafe(blurEntry);
                            session.bgRecCanvas = null;
                        }
                    }
                    ACTIVE_BLUR_SESSION.remove();
                    BlurRenderNodeHelper.endContentRecordingSafe(blurEntry);
                    BlurRenderNodeHelper.setHasInternalBg(
                            blurEntry, session.bgRecorded && (session.bgDrewShape || session.bgReturnedTrue));
                }

                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st)) return;
                CellFilterDecision dec = evaluateCell(cell);
                if (dec == null) {
                    clearRehideTracking(cell);
                    return;
                }
                if (canvas == null) return;
                if (dec.shouldMask) {
                    clearRehideTracking(cell);
                    if (dec.displayMode == MessageFilterConfig.MODE_BLUR) {
                        CapturedBubbleShape shape = getValidBubbleShape(cell, getCellMessageObject(cell));
                        drawBlurFilteredOverlay(cell, canvas, blurEntry, shape, dec.result);
                        if (session != null && !session.hadShapeBefore && shape != null) {
                            // First frame just discovered exact MessageDrawable Path; tighten contentNode TileMode on next vsync
                            cell.postOnAnimation(cell::invalidate);
                        }
                    }
                } else if (dec.showRehidePill) {
                    drawRevealedRehidePill(cell, canvas);
                } else {
                    clearRehideTracking(cell);
                }
            }

            @Override
            public int onBeforeBackgroundDraw(
                    View cell, Canvas[] canvasHolder, boolean insideOnDraw, boolean returnsBoolean) {
                if (insideOnDraw) {
                    // Inside ChatMessageCell#onDraw: redirect bubble background drawing away from
                    // the blurred content RenderNode into our crisp unblurred bg RenderNode.
                    ActiveBlurSession session = ACTIVE_BLUR_SESSION.get();
                    if (session != null && session.cell == cell && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        if (session.bgDepth == 0 && !session.bgRecorded) {
                            session.bgRecCanvas = BlurRenderNodeHelper.beginBgRecording(
                                    session.blurEntry, cell.getWidth(), cell.getHeight());
                            session.bgRecorded = (session.bgRecCanvas != null);
                        }
                        session.bgDepth++;
                        if (session.bgRecCanvas != null) {
                            canvasHolder[0] = session.bgRecCanvas;
                        }
                        return MessageBubblePipeline.BG_REDIRECTED;
                    }
                    return MessageBubblePipeline.BG_PASSTHROUGH;
                }

                // External call from ChatActivityFragmentView#dispatchDraw / ChatListView
                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st)) return MessageBubblePipeline.BG_PASSTHROUGH;
                CellFilterDecision dec = evaluateCell(cell);
                if (dec == null || !dec.shouldMask) return MessageBubblePipeline.BG_PASSTHROUGH;
                return dec.displayMode == MessageFilterConfig.MODE_BLUR
                        ? MessageBubblePipeline.BG_PASSTHROUGH
                        : MessageBubblePipeline.BG_SKIP;
            }

            @Override
            public void onAfterBackgroundDraw(View cell, boolean insideOnDraw, boolean returnedTrue) {
                if (!insideOnDraw || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
                ActiveBlurSession session = ACTIVE_BLUR_SESSION.get();
                if (session == null || session.cell != cell) return;
                if (returnedTrue) {
                    session.bgReturnedTrue = true;
                }
                if (session.bgDepth > 0) {
                    session.bgDepth--;
                    if (session.bgDepth == 0 && session.bgRecCanvas != null) {
                        BlurRenderNodeHelper.endBgRecordingSafe(session.blurEntry);
                        session.bgRecCanvas = null;
                    }
                }
            }

            @Override
            public boolean shouldSuppressExternalDraw(View cell) {
                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st)) return false;
                CellFilterDecision dec = evaluateCell(cell);
                return dec != null && dec.shouldMask;
            }

            @Override
            public void onAfterExternalDraw(View cell) {
                syncRevealedSideButtonIfMoved(cell);
            }

            @Override
            public boolean shouldSuppressOverlays(View cell) {
                if (!isRuntimeActive(MessageFilterConfig.getState())) return false;
                CellFilterDecision dec = evaluateCell(cell);
                return dec != null && dec.shouldMask;
            }

            @Override
            public int overrideBackgroundBound(View cell, int boundKind) {
                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st)) return MessageBubblePipeline.BOUND_PASSTHROUGH;
                CellFilterDecision dec = evaluateCell(cell);
                if (dec == null || !dec.shouldMask) return MessageBubblePipeline.BOUND_PASSTHROUGH;
                if (dec.displayMode != MessageFilterConfig.MODE_HIDE
                        && dec.displayMode != MessageFilterConfig.MODE_COMPACT) {
                    return MessageBubblePipeline.BOUND_PASSTHROUGH;
                }
                if (boundKind == MessageBubblePipeline.BOUND_LAYOUT_HEIGHT) {
                    return dec.displayMode == MessageFilterConfig.MODE_HIDE
                            ? 0
                            : dp(cell.getContext(), COMPACT_ROW_HEIGHT_DP);
                }
                return 0;
            }

            @Override
            public boolean shouldSuppressAvatarImage(View cell) {
                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st)) return false;
                CellFilterDecision dec = evaluateCell(cell);
                return dec != null && dec.shouldMask && dec.displayMode == MessageFilterConfig.MODE_HIDE;
            }

            @Override
            public Boolean onTouchEvent(View cell, MotionEvent ev) {
                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st)) return null;
                CellFilterDecision dec = evaluateCell(cell);
                if (dec == null) return null;

                int action = ev.getActionMasked();
                // Revealed message: handle taps ONLY inside the floating Re-hide pill
                if (!dec.shouldMask) {
                    if (!dec.showRehidePill) return null;
                    RectF pillRect = REHIDE_PILL_RECTS.get(cell);
                    if (action == MotionEvent.ACTION_DOWN) {
                        if (pillRect != null && isInsideRehideHitBox(cell.getContext(), pillRect, ev.getX(), ev.getY())) {
                            REHIDE_TOUCH_DOWN.put(cell, new float[]{ev.getX(), ev.getY()});
                            return Boolean.TRUE;
                        }
                    } else if (REHIDE_TOUCH_DOWN.containsKey(cell)) {
                        if (action == MotionEvent.ACTION_UP) {
                            float[] start = REHIDE_TOUCH_DOWN.remove(cell);
                            if (start != null) {
                                int slop = ViewConfiguration.get(cell.getContext()).getScaledTouchSlop();
                                float dx = ev.getX() - start[0];
                                float dy = ev.getY() - start[1];
                                if (dx * dx + dy * dy <= slop * slop
                                        && pillRect != null
                                        && isInsideRehideHitBox(cell.getContext(), pillRect, ev.getX(), ev.getY())) {
                                    unrevealKeys(dec.revealKeys);
                                    refreshVisibleViews();
                                }
                            }
                            return Boolean.TRUE;
                        } else if (action == MotionEvent.ACTION_CANCEL) {
                            REHIDE_TOUCH_DOWN.remove(cell);
                            return Boolean.TRUE;
                        } else {
                            return Boolean.TRUE;
                        }
                    }
                    return null;
                }

                if (dec.displayMode == MessageFilterConfig.MODE_HIDE) {
                    return Boolean.FALSE;
                }

                if (action == MotionEvent.ACTION_DOWN) {
                    if (dec.displayMode == MessageFilterConfig.MODE_COMPACT) {
                        RectF compactRect = COMPACT_BUBBLE_RECTS.get(cell);
                        if (compactRect != null
                                && !isInsideRehideHitBox(cell.getContext(), compactRect, ev.getX(), ev.getY())) {
                            return Boolean.FALSE;
                        }
                    }
                    TOUCH_DOWN.put(cell, new float[]{ev.getX(), ev.getY()});
                    return Boolean.TRUE;
                } else if (action == MotionEvent.ACTION_UP) {
                    float[] start = TOUCH_DOWN.remove(cell);
                    if (start != null) {
                        int slop = ViewConfiguration.get(cell.getContext()).getScaledTouchSlop();
                        float dx = ev.getX() - start[0];
                        float dy = ev.getY() - start[1];
                        if (dx * dx + dy * dy <= slop * slop) {
                            revealKeys(dec.revealKeys);
                            refreshVisibleViews();
                        }
                    }
                    return Boolean.TRUE;
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    TOUCH_DOWN.remove(cell);
                    return Boolean.TRUE;
                } else {
                    return Boolean.TRUE;
                }
            }
        });

        MessageBubblePipeline.registerShapeListener(new MessageBubblePipeline.BubbleShapeListener() {
            @Override
            public boolean wantsShapeCapture(View cell) {
                State st = MessageFilterConfig.getState();
                if (!isRuntimeActive(st) || st.displayMode != MessageFilterConfig.MODE_BLUR) {
                    return false;
                }
                CellFilterDecision dec = evaluateCell(cell);
                return dec != null && dec.shouldMask && dec.displayMode == MessageFilterConfig.MODE_BLUR;
            }

            @Override
            public void onBubbleShapeCaptured(MessageBubblePipeline.BubbleSurface surface) {
                if (surface == null || surface.cell == null || surface.path == null) return;
                Context ctx = surface.cell.getContext();
                if (surface.bounds.width() < dp(ctx, 36f) || surface.bounds.height() < dp(ctx, 18f)) {
                    return;
                }
                Path copy = new Path(surface.path);
                RectF pb = new RectF(surface.bounds);
                CELL_BUBBLE_SHAPES.put(surface.cell, new CapturedBubbleShape(surface.messageObject, copy, pb));
                ActiveBlurSession session = ACTIVE_BLUR_SESSION.get();
                if (session != null && session.cell == surface.cell) {
                    session.bgDrewShape = true;
                }
            }
        });

        MessageBubblePipeline.registerCellBindObserver((cell, rawMsgObj) -> {
            CachedCellEval prev = CELL_EVAL_CACHE.remove(cell);
            if (prev != null && prev.rawMsgObj != rawMsgObj) {
                CELL_BUBBLE_SHAPES.remove(cell);
                COMPACT_BUBBLE_RECTS.remove(cell);
                clearRehideTracking(cell);
            }
        });
    }

    private static final class CellFilterDecision {
        final boolean shouldMask;
        final boolean showRehidePill;
        final boolean outgoing;
        final int displayMode;
        final MatchResult result;
        final List<String> revealKeys;

        CellFilterDecision(
                boolean shouldMask,
                boolean showRehidePill,
                boolean outgoing,
                int displayMode,
                MatchResult result,
                List<String> revealKeys) {
            this.shouldMask = shouldMask;
            this.showRehidePill = showRehidePill;
            this.outgoing = outgoing;
            this.displayMode = displayMode;
            this.result = result;
            this.revealKeys = revealKeys;
        }
    }

    private static final class CachedCellEval {
        final Object rawMsgObj;
        final Object group;
        final int configVersion;
        final int revealEpoch;
        final CellFilterDecision decision;

        CachedCellEval(Object rawMsgObj, Object group, int configVersion, int revealEpoch, CellFilterDecision decision) {
            this.rawMsgObj = rawMsgObj;
            this.group = group;
            this.configVersion = configVersion;
            this.revealEpoch = revealEpoch;
            this.decision = decision;
        }
    }

    private static CellFilterDecision evaluateCell(View cell) {
        if (cell == null) return null;
        Object rawMsgObj = getCellMessageObject(cell);
        if (rawMsgObj == null) return null;
        Object group = getCellGroup(cell);
        int cfgVer = MessageFilterConfig.getVersion();
        int revEpoch = REVEAL_EPOCH.get();

        CachedCellEval cached = CELL_EVAL_CACHE.get(cell);
        if (cached != null
                && cached.rawMsgObj == rawMsgObj
                && cached.group == group
                && cached.configVersion == cfgVer
                && cached.revealEpoch == revEpoch) {
            return cached.decision;
        }
        return evaluateAndCache(cell, rawMsgObj, group, cfgVer, revEpoch);
    }

    private static CellFilterDecision evaluateAndCache(
            View cell, Object rawMsgObj, Object group, int cfgVer, int revEpoch) {
        CellFilterDecision dec = computeCellDecision(rawMsgObj, group);
        CELL_EVAL_CACHE.put(cell, new CachedCellEval(rawMsgObj, group, cfgVer, revEpoch, dec));
        return dec;
    }

    private static CellFilterDecision computeCellDecision(Object rawMsgObj, Object group) {
        MessageSnapshot snap = MessageSnapshotExtractor.fromMessageObject(rawMsgObj, group);
        if (snap == null) return null;

        MatchResult res = MessageFilterEngine.evaluateCachedForChatView(snap);
        if (!res.isMatched()) {
            return null;
        }

        State st = MessageFilterConfig.getState();
        int mode = st != null ? st.displayMode : MessageFilterConfig.MODE_COMPACT;

        String key = revealKey(snap.dialogId, snap.messageId);
        boolean revealed = REVEALED_MESSAGE_KEYS.contains(key);
        boolean showRehidePill = true;

        List<String> keys = new ArrayList<>();
        keys.add(key);
        if (group != null) {
            // Collect all sibling album keys so Reveal AND Re-hide always stay in sync across the album
            try {
                List<?> siblings = MessageSnapshotExtractor.extractGroupedMessageList(group);
                if (siblings != null && !siblings.isEmpty()) {
                    showRehidePill = siblings.get(0) == rawMsgObj;
                    for (Object sib : siblings) {
                        MessageSnapshot ss = MessageSnapshotExtractor.fromMessageObject(sib, null);
                        if (ss != null) {
                            String sk = revealKey(ss.dialogId, ss.messageId);
                            if (REVEALED_MESSAGE_KEYS.contains(sk)) {
                                revealed = true;
                            }
                            if (!keys.contains(sk)) {
                                keys.add(sk);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (revealed) {
            return new CellFilterDecision(false, showRehidePill, snap.outgoing, mode, res, keys);
        }
        return new CellFilterDecision(true, false, snap.outgoing, mode, res, keys);
    }

    private static void revealKeys(List<String> keys) {
        if (keys == null) return;
        REVEALED_MESSAGE_KEYS.addAll(keys);
        REVEAL_EPOCH.incrementAndGet();
    }

    private static void unrevealKeys(List<String> keys) {
        if (keys == null) return;
        REVEALED_MESSAGE_KEYS.removeAll(keys);
        REVEAL_EPOCH.incrementAndGet();
    }

    private static String revealKey(long dialogId, int msgId) {
        return dialogId + ":" + msgId;
    }

    private static void drawCompactFilteredPill(View cell, Canvas canvas, CellFilterDecision dec) {
        Context ctx = cell.getContext();
        int w = cell.getWidth();
        int h = cell.getHeight();
        if (w <= 0 || h <= 0) return;

        boolean light = isLightThemeSafe();
        boolean rtl = Translator.isRtl();
        boolean hasAvatar = !dec.outgoing && hasVisibleAvatar(cell);

        TITLE_PAINT.setTextSize(sp(ctx, 13f));
        TITLE_PAINT.setTypeface(BANNER_TITLE_TF);

        ACTION_PAINT.setTextSize(sp(ctx, 11.5f));
        ACTION_PAINT.setTypeface(BANNER_ACTION_TF);

        String reasonTag = formatShortReason(dec.result);
        String labelRaw = Translator.get(Keys.FilterBannerLabel)
                + (reasonTag != null ? " \u00B7 " + reasonTag : "");
        String actionRaw = Translator.get(Keys.FilterTapToReveal);

        float padV = dpf(ctx, 3f);
        float innerPadStart = dpf(ctx, 12f);
        float innerPadEnd = dpf(ctx, 7f);
        float iconSize = dpf(ctx, 15f);
        float iconGap = dpf(ctx, 8f);
        float midGap = dpf(ctx, 10f);
        float actionPadH = dpf(ctx, 10f);
        float actionTextW = ACTION_PAINT.measureText(actionRaw);
        float actionChipW = actionTextW + actionPadH * 2f;
        float labelFullW = TITLE_PAINT.measureText(labelRaw);
        float desiredW = innerPadStart + iconSize + iconGap + labelFullW + midGap + actionChipW + innerPadEnd;

        int bgLeft = invokeIntMethod(cachedBgLeftMethod, cell, 0);
        int bgRight = invokeIntMethod(cachedBgRightMethod, cell, 0);
        float tailInset = dpf(ctx, 6f);
        float bubbleLeft;
        float bubbleRight;
        if (dec.outgoing) {
            bubbleRight = (bgRight >= w - dpf(ctx, 20f) && bgRight <= w - dpf(ctx, 4f))
                    ? (bgRight - tailInset)
                    : (w - dpf(ctx, 14f));
            float maxW = Math.max(dpf(ctx, 140f), bubbleRight - dpf(ctx, 14f));
            float bubbleW = Math.min(maxW, Math.max(dpf(ctx, 160f), desiredW));
            bubbleLeft = bubbleRight - bubbleW;
        } else {
            if (hasAvatar) {
                bubbleLeft = (bgLeft >= dpf(ctx, 44f) && bgLeft <= dpf(ctx, 72f))
                        ? (bgLeft + tailInset)
                        : dpf(ctx, 58f);
            } else {
                bubbleLeft = (bgLeft >= dpf(ctx, 4f) && bgLeft <= dpf(ctx, 20f))
                        ? (bgLeft + tailInset)
                        : dpf(ctx, 14f);
            }
            float maxW = Math.max(dpf(ctx, 140f), w - bubbleLeft - dpf(ctx, 14f));
            float bubbleW = Math.min(maxW, Math.max(dpf(ctx, 160f), desiredW));
            bubbleRight = bubbleLeft + bubbleW;
        }

        TMP_RECT.set(bubbleLeft, padV, bubbleRight, h - padV);
        RectF savedRect = COMPACT_BUBBLE_RECTS.get(cell);
        if (savedRect == null) {
            savedRect = new RectF();
            COMPACT_BUBBLE_RECTS.put(cell, savedRect);
        }
        savedRect.set(TMP_RECT);

        // Draw Telegram's real MessageDrawable shell at compact 46dp height (preserving theme colors,
        // outgoing gradients, native bubbleRadius, curved tail, LiquidGlass opacity, and Deleted highlight)
        int shellTop = Math.max(0, Math.round(padV - dpf(ctx, 1.5f)));
        int shellBottom = Math.min(h, Math.round(h - padV + dpf(ctx, 2f)));
        int shellLeft;
        int shellRight;
        if (dec.outgoing) {
            shellLeft = Math.max(0, Math.round(bubbleLeft - dpf(ctx, 1.5f)));
            shellRight = Math.min(w, Math.round(bubbleRight + tailInset + dpf(ctx, 1f)));
        } else {
            shellLeft = Math.max(0, Math.round(bubbleLeft - tailInset - dpf(ctx, 1f)));
            shellRight = Math.min(w, Math.round(bubbleRight + dpf(ctx, 1.5f)));
        }
        TMP_SHELL_RECT.set(shellLeft, shellTop, shellRight, shellBottom);

        if (!MessageBubblePipeline.drawNativeBubbleShell(
                cell, canvas, TMP_SHELL_RECT, dec.outgoing, false, false, TMP_SHELL_RESULT)) {
            return;
        }
        boolean darkSurface = TMP_SHELL_RESULT.darkSurface;

        int titleColor;
        int iconColor;
        int actionTextColor;
        int actionChipBg;
        if (!darkSurface) {
            titleColor = 0xFF334155;
            iconColor = 0xFF64748B;
            actionTextColor = 0xFF2563EB;
            actionChipBg = Color.argb(24, 37, 99, 235);
        } else if (light) {
            // Light theme with saturated outgoing gradient bubble (e.g. Telegram Day Blue)
            titleColor = 0xF2FFFFFF;
            iconColor = 0xCCFFFFFF;
            actionTextColor = 0xFFFFFFFF;
            actionChipBg = Color.argb(48, 255, 255, 255);
        } else {
            titleColor = 0xFFE2E8F0;
            iconColor = 0xFF94A3B8;
            actionTextColor = 0xFF93C5FD;
            actionChipBg = Color.argb(40, 96, 165, 250);
        }
        TITLE_PAINT.setColor(titleColor);
        ACTION_PAINT.setColor(actionTextColor);
        PILL_BG_PAINT.setStyle(Paint.Style.FILL);

        float chipH = Math.min(TMP_RECT.height() - dpf(ctx, 12f), dpf(ctx, 26f));
        float chipTop = TMP_RECT.centerY() - chipH / 2f;
        float chipR = chipH / 2f;
        float maxLabelW = Math.max(
                dpf(ctx, 48f),
                TMP_RECT.width() - innerPadStart - iconSize - iconGap - midGap - actionChipW - innerPadEnd);
        CharSequence ellipsizedLabel = TextUtils.ellipsize(labelRaw, TITLE_PAINT, maxLabelW, TextUtils.TruncateAt.END);

        Paint.FontMetrics titleFm = TITLE_PAINT.getFontMetrics();
        float titleBaseline = TMP_RECT.centerY() - (titleFm.ascent + titleFm.descent) / 2f;
        Paint.FontMetrics actFm = ACTION_PAINT.getFontMetrics();
        float actBaseline = TMP_RECT.centerY() - (actFm.ascent + actFm.descent) / 2f;

        if (rtl) {
            float iconCx = TMP_RECT.right - innerPadStart - iconSize / 2f;
            drawEyeOffIcon(ctx, canvas, iconCx, TMP_RECT.centerY(), 0.88f, iconColor);

            TITLE_PAINT.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(
                    ellipsizedLabel, 0, ellipsizedLabel.length(),
                    TMP_RECT.right - innerPadStart - iconSize - iconGap, titleBaseline, TITLE_PAINT);

            float chipLeft = TMP_RECT.left + innerPadEnd;
            TMP_CHIP_RECT.set(chipLeft, chipTop, chipLeft + actionChipW, chipTop + chipH);
            PILL_BG_PAINT.setColor(actionChipBg);
            canvas.drawRoundRect(TMP_CHIP_RECT, chipR, chipR, PILL_BG_PAINT);

            ACTION_PAINT.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(actionRaw, TMP_CHIP_RECT.centerX(), actBaseline, ACTION_PAINT);
        } else {
            float iconCx = TMP_RECT.left + innerPadStart + iconSize / 2f;
            drawEyeOffIcon(ctx, canvas, iconCx, TMP_RECT.centerY(), 0.88f, iconColor);

            TITLE_PAINT.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(
                    ellipsizedLabel, 0, ellipsizedLabel.length(),
                    TMP_RECT.left + innerPadStart + iconSize + iconGap, titleBaseline, TITLE_PAINT);

            float chipRight = TMP_RECT.right - innerPadEnd;
            TMP_CHIP_RECT.set(chipRight - actionChipW, chipTop, chipRight, chipTop + chipH);
            PILL_BG_PAINT.setColor(actionChipBg);
            canvas.drawRoundRect(TMP_CHIP_RECT, chipR, chipR, PILL_BG_PAINT);

            ACTION_PAINT.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(actionRaw, TMP_CHIP_RECT.centerX(), actBaseline, ACTION_PAINT);
        }
    }

    private static boolean hasVisibleAvatar(View cell) {
        return MessageBubblePipeline.hasVisibleAvatar(cell);
    }

    private static final class CapturedBubbleShape {
        final Object rawMsgObj;
        final Path path;
        final RectF bounds;

        CapturedBubbleShape(Object rawMsgObj, Path path, RectF bounds) {
            this.rawMsgObj = rawMsgObj;
            this.path = path;
            this.bounds = bounds;
        }
    }

    private static CapturedBubbleShape getValidBubbleShape(View cell, Object rawMsgObj) {
        if (cell == null || rawMsgObj == null) return null;
        CapturedBubbleShape shape = CELL_BUBBLE_SHAPES.get(cell);
        if (shape == null || shape.rawMsgObj != rawMsgObj) return null;
        int tol = dp(cell.getContext(), 8f);
        if (shape.bounds.right > cell.getWidth() + tol || shape.bounds.bottom > cell.getHeight() + tol) {
            return null;
        }
        return shape;
    }

    private static void resolveBlurFallbackRect(View cell, RectF out) {
        Context ctx = cell.getContext();
        int w = cell.getWidth();
        int h = cell.getHeight();
        int bgL = invokeIntMethod(cachedBgLeftMethod, cell, 0);
        int bgT = invokeIntMethod(cachedBgTopMethod, cell, 0);
        int bgR = invokeIntMethod(cachedBgRightMethod, cell, 0);
        int bgB = invokeIntMethod(cachedBgBottomMethod, cell, 0);
        if (bgR - bgL >= dp(ctx, 48f) && bgB - bgT >= dp(ctx, 28f)
                && bgL >= -dp(ctx, 2f) && bgR <= w + dp(ctx, 4f)
                && bgT >= -dp(ctx, 2f) && bgB <= h + dp(ctx, 4f)) {
            out.set(Math.max(0f, bgL), Math.max(0f, bgT), Math.min(w, bgR), Math.min(h, bgB));
        } else {
            out.set(0f, 0f, Math.max(1f, w), Math.max(1f, h));
        }
    }

    private static void drawBlurFilteredOverlay(
            View cell,
            Canvas canvas,
            Object blurEntry,
            CapturedBubbleShape shape,
            MatchResult result) {
        Context ctx = cell.getContext();
        int w = cell.getWidth();
        int h = cell.getHeight();
        if (w <= 0 || h <= 0) return;

        boolean light = isLightThemeSafe();
        RectF bounds = new RectF();
        if (shape != null) {
            bounds.set(shape.bounds);
        } else {
            resolveBlurFallbackRect(cell, bounds);
        }

        if (blurEntry != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Layer 1: crisp unblurred native Telegram bubble + curved tail + drop shadow (when drawn inside onDraw)
            BlurRenderNodeHelper.drawBgNodeIfPresent(canvas, blurEntry);
            // Layer 2: GPU-blurred message content strictly clipped to Telegram's exact MessageDrawable Path
            if (shape != null) {
                int save = canvas.save();
                canvas.clipPath(shape.path);
                BlurRenderNodeHelper.drawContentNode(canvas, blurEntry);
                SCRIM_PAINT.setStyle(Paint.Style.FILL);
                SCRIM_PAINT.setColor(light ? Color.argb(28, 255, 255, 255) : Color.argb(34, 14, 20, 28));
                canvas.drawPath(shape.path, SCRIM_PAINT);
                canvas.restoreToCount(save);
            } else {
                // Bubbleless message (sticker / round video note / big emoji) or album tile
                BlurRenderNodeHelper.drawContentNode(canvas, blurEntry);
            }
        } else {
            // API < 31 / software canvas fallback: still matches exact native bubble Path when available
            SCRIM_PAINT.setStyle(Paint.Style.FILL);
            SCRIM_PAINT.setColor(light ? Color.argb(236, 238, 243, 250) : Color.argb(236, 24, 33, 45));
            if (shape != null) {
                canvas.drawPath(shape.path, SCRIM_PAINT);
            } else {
                float radius = Math.min(dpf(ctx, 16f), Math.min(bounds.width(), bounds.height()) * 0.42f);
                canvas.drawRoundRect(bounds, radius, radius, SCRIM_PAINT);
            }
        }

        // Compute visual body bounds for badge centering (nudge past ~6dp bubble tail protrusion)
        RectF badgeBounds = new RectF(bounds);
        if (shape != null && badgeBounds.width() > dpf(ctx, 72f)) {
            float tailNudge = dpf(ctx, 6f);
            if (badgeBounds.left < w - badgeBounds.right) {
                badgeBounds.left += tailNudge;
            } else if (w - badgeBounds.right < badgeBounds.left) {
                badgeBounds.right -= tailNudge;
            }
        }
        drawBlurCenteredBadge(ctx, canvas, badgeBounds, light, result);
    }

    /**
     * Draws a Telegram-spoiler-style centered dark frosted capsule badge over a blurred message bubble.
     * Adapts automatically between a compact 2-line pill (tall/media bubbles) and a 1-line pill (short text).
     */
    private static void drawBlurCenteredBadge(
            Context ctx, Canvas canvas, RectF bubble, boolean light, MatchResult result) {
        boolean rtl = Translator.isRtl();
        String reasonTag = formatShortReason(result);
        String primaryRaw = Translator.get(Keys.FilterBannerLabel)
                + (reasonTag != null ? " \u00B7 " + reasonTag : "");
        String actionRaw = Translator.get(Keys.FilterTapToReveal);

        float maxPillW = Math.max(dpf(ctx, 88f), bubble.width() - dpf(ctx, 24f));
        boolean twoLine = bubble.height() >= dpf(ctx, 76f);

        float iconSize = dpf(ctx, 16f);
        float iconGap = dpf(ctx, 9f);
        float padH = dpf(ctx, twoLine ? 15f : 12f);

        if (twoLine) {
            TITLE_PAINT.setTextSize(sp(ctx, 13f));
            TITLE_PAINT.setTypeface(BANNER_TITLE_TF);
            TITLE_PAINT.setColor(Color.WHITE);
            TITLE_PAINT.setTextAlign(Paint.Align.LEFT);

            ACTION_PAINT.setTextSize(sp(ctx, 11.5f));
            ACTION_PAINT.setTypeface(BANNER_ACTION_TF);
            ACTION_PAINT.setColor(0xFF93C5FD);
            ACTION_PAINT.setTextAlign(Paint.Align.LEFT);

            float maxTextW = Math.max(dpf(ctx, 48f), maxPillW - padH * 2f - iconSize - iconGap);
            CharSequence line1 = TextUtils.ellipsize(primaryRaw, TITLE_PAINT, maxTextW, TextUtils.TruncateAt.END);
            CharSequence line2 = TextUtils.ellipsize(actionRaw, ACTION_PAINT, maxTextW, TextUtils.TruncateAt.END);
            float textW = Math.max(
                    TITLE_PAINT.measureText(line1, 0, line1.length()),
                    ACTION_PAINT.measureText(line2, 0, line2.length()));

            Paint.FontMetrics fm1 = TITLE_PAINT.getFontMetrics();
            Paint.FontMetrics fm2 = ACTION_PAINT.getFontMetrics();
            float h1 = fm1.descent - fm1.ascent;
            float h2 = fm2.descent - fm2.ascent;
            float lineGap = dpf(ctx, 2.5f);
            float padV = dpf(ctx, 10f);

            float pillW = Math.min(maxPillW, padH * 2f + iconSize + iconGap + textW);
            float pillH = Math.min(bubble.height() - dpf(ctx, 12f), padV * 2f + h1 + lineGap + h2);
            float left = bubble.centerX() - pillW / 2f;
            float top = bubble.centerY() - pillH / 2f;
            float pillR = dpf(ctx, 18f);

            TMP_RECT.set(left, top, left + pillW, top + pillH);
            PILL_BG_PAINT.setStyle(Paint.Style.FILL);
            PILL_BG_PAINT.setColor(light ? Color.argb(176, 18, 25, 36) : Color.argb(200, 10, 15, 24));
            canvas.drawRoundRect(TMP_RECT, pillR, pillR, PILL_BG_PAINT);

            PILL_BORDER_PAINT.setStyle(Paint.Style.STROKE);
            PILL_BORDER_PAINT.setStrokeWidth(Math.max(1f, dpf(ctx, 0.8f)));
            PILL_BORDER_PAINT.setColor(Color.argb(52, 255, 255, 255));
            canvas.drawRoundRect(TMP_RECT, pillR, pillR, PILL_BORDER_PAINT);

            float iconCx = rtl ? (TMP_RECT.right - padH - iconSize / 2f) : (TMP_RECT.left + padH + iconSize / 2f);
            drawEyeOffIcon(ctx, canvas, iconCx, TMP_RECT.centerY());

            float textBlockTop = TMP_RECT.centerY() - (h1 + lineGap + h2) / 2f;
            float y1 = textBlockTop - fm1.ascent;
            float y2 = textBlockTop + h1 + lineGap - fm2.ascent;
            if (rtl) {
                float textRight = TMP_RECT.right - padH - iconSize - iconGap;
                TITLE_PAINT.setTextAlign(Paint.Align.RIGHT);
                ACTION_PAINT.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(line1, 0, line1.length(), textRight, y1, TITLE_PAINT);
                canvas.drawText(line2, 0, line2.length(), textRight, y2, ACTION_PAINT);
            } else {
                float textLeft = TMP_RECT.left + padH + iconSize + iconGap;
                canvas.drawText(line1, 0, line1.length(), textLeft, y1, TITLE_PAINT);
                canvas.drawText(line2, 0, line2.length(), textLeft, y2, ACTION_PAINT);
            }
        } else {
            TITLE_PAINT.setTextSize(sp(ctx, 12f));
            TITLE_PAINT.setTypeface(BANNER_TITLE_TF);
            TITLE_PAINT.setColor(Color.WHITE);
            TITLE_PAINT.setTextAlign(Paint.Align.LEFT);

            float maxTextW = Math.max(dpf(ctx, 40f), maxPillW - padH * 2f - iconSize - iconGap);
            CharSequence line = TextUtils.ellipsize(primaryRaw, TITLE_PAINT, maxTextW, TextUtils.TruncateAt.END);
            float textW = TITLE_PAINT.measureText(line, 0, line.length());
            Paint.FontMetrics fm = TITLE_PAINT.getFontMetrics();

            float pillW = Math.min(maxPillW, padH * 2f + iconSize + iconGap + textW);
            float pillH = Math.min(bubble.height() - dpf(ctx, 6f), dpf(ctx, 30f));
            float left = bubble.centerX() - pillW / 2f;
            float top = bubble.centerY() - pillH / 2f;
            float pillR = pillH / 2f;

            TMP_RECT.set(left, top, left + pillW, top + pillH);
            PILL_BG_PAINT.setStyle(Paint.Style.FILL);
            PILL_BG_PAINT.setColor(light ? Color.argb(176, 18, 25, 36) : Color.argb(200, 10, 15, 24));
            canvas.drawRoundRect(TMP_RECT, pillR, pillR, PILL_BG_PAINT);

            PILL_BORDER_PAINT.setStyle(Paint.Style.STROKE);
            PILL_BORDER_PAINT.setStrokeWidth(Math.max(1f, dpf(ctx, 0.75f)));
            PILL_BORDER_PAINT.setColor(Color.argb(50, 255, 255, 255));
            canvas.drawRoundRect(TMP_RECT, pillR, pillR, PILL_BORDER_PAINT);

            float iconCx = rtl ? (TMP_RECT.right - padH - iconSize / 2f) : (TMP_RECT.left + padH + iconSize / 2f);
            drawEyeOffIcon(ctx, canvas, iconCx, TMP_RECT.centerY());

            float baseline = TMP_RECT.centerY() - (fm.ascent + fm.descent) / 2f;
            if (rtl) {
                TITLE_PAINT.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(line, 0, line.length(), TMP_RECT.right - padH - iconSize - iconGap, baseline, TITLE_PAINT);
            } else {
                canvas.drawText(line, 0, line.length(), TMP_RECT.left + padH + iconSize + iconGap, baseline, TITLE_PAINT);
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static final class BlurRenderNodeHelper {
        private static final long ASYNC_MEDIA_REFRESH_DELAY_MS = 280L;
        private static final int MAX_ASYNC_MEDIA_RECORDS = 3;

        private static final class BlurNodeEntry {
            final RenderNode contentNode = new RenderNode("tvf_blur_content");
            final RenderNode bgNode = new RenderNode("tvf_blur_bg");
            boolean hasInternalBg;
            Object rawMsgObj;
            int cellWidth;
            int cellHeight;
            int contentWidth;
            int contentHeight;
            boolean light;
            int configVersion;
            boolean hasBubbleShape;
            int surfaceStateKey;
            int recordCount;
            long lastRecordedMs;
        }

        private static final Map<View, BlurNodeEntry> ENTRIES = Collections.synchronizedMap(new WeakHashMap<>());

        static Object tryGetCachedEntry(
                View cell,
                Object rawMsgObj,
                int cellW,
                int cellH,
                RectF contentRect,
                boolean light,
                int configVersion,
                boolean hasBubbleShape,
                int surfaceStateKey) {
            BlurNodeEntry e = ENTRIES.get(cell);
            if (e == null || !e.contentNode.hasDisplayList()) return null;
            if (e.hasInternalBg && !e.bgNode.hasDisplayList()) return null;
            int left = Math.round(contentRect.left);
            int top = Math.round(contentRect.top);
            int right = Math.round(contentRect.right);
            int bottom = Math.round(contentRect.bottom);
            int bw = right - left;
            int bh = bottom - top;
            if (bw <= 0 || bh <= 0) return null;
            if (e.rawMsgObj != rawMsgObj
                    || e.cellWidth != cellW
                    || e.cellHeight != cellH
                    || e.contentWidth != bw
                    || e.contentHeight != bh
                    || e.light != light
                    || e.configVersion != configVersion
                    || e.hasBubbleShape != hasBubbleShape
                    || e.surfaceStateKey != surfaceStateKey) {
                return null;
            }
            if (e.recordCount < MAX_ASYNC_MEDIA_RECORDS
                    && (android.os.SystemClock.uptimeMillis() - e.lastRecordedMs) >= ASYNC_MEDIA_REFRESH_DELAY_MS) {
                return null;
            }
            e.contentNode.setPosition(left, top, right, bottom);
            if (e.hasInternalBg) {
                e.bgNode.setPosition(0, 0, cellW, cellH);
            }
            return e;
        }

        static Object acquireEntry(
                View cell,
                Object rawMsgObj,
                int cellW,
                int cellH,
                RectF contentRect,
                boolean light,
                int configVersion,
                boolean hasBubbleShape,
                int surfaceStateKey) {
            BlurNodeEntry e = ENTRIES.get(cell);
            if (e == null) {
                e = new BlurNodeEntry();
                ENTRIES.put(cell, e);
            }
            int bw = Math.round(contentRect.right) - Math.round(contentRect.left);
            int bh = Math.round(contentRect.bottom) - Math.round(contentRect.top);
            boolean keyChanged = e.rawMsgObj != rawMsgObj
                    || e.cellWidth != cellW
                    || e.cellHeight != cellH
                    || e.contentWidth != bw
                    || e.contentHeight != bh
                    || e.light != light
                    || e.configVersion != configVersion
                    || e.hasBubbleShape != hasBubbleShape
                    || e.surfaceStateKey != surfaceStateKey;
            if (keyChanged) {
                e.rawMsgObj = rawMsgObj;
                e.cellWidth = cellW;
                e.cellHeight = cellH;
                e.contentWidth = bw;
                e.contentHeight = bh;
                e.light = light;
                e.configVersion = configVersion;
                e.hasBubbleShape = hasBubbleShape;
                e.surfaceStateKey = surfaceStateKey;
                e.hasInternalBg = false;
                e.recordCount = 0;
            }
            e.recordCount++;
            e.lastRecordedMs = android.os.SystemClock.uptimeMillis();
            return e;
        }

        static Canvas beginContentRecording(Object entryObj, RectF contentRect, float blurRadiusPx) {
            BlurNodeEntry e = (BlurNodeEntry) entryObj;
            int left = Math.round(contentRect.left);
            int top = Math.round(contentRect.top);
            int right = Math.round(contentRect.right);
            int bottom = Math.round(contentRect.bottom);
            int bw = right - left;
            int bh = bottom - top;
            if (bw <= 0 || bh <= 0) return null;

            e.contentNode.setPosition(left, top, right, bottom);
            e.contentNode.setRenderEffect(RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP));
            RecordingCanvas rc = e.contentNode.beginRecording(bw, bh);
            rc.translate(-left, -top);
            return rc;
        }

        static void endContentRecordingSafe(Object entryObj) {
            try {
                ((BlurNodeEntry) entryObj).contentNode.endRecording();
            } catch (Throwable ignored) {}
        }

        static Canvas beginBgRecording(Object entryObj, int cellW, int cellH) {
            if (cellW <= 0 || cellH <= 0) return null;
            BlurNodeEntry e = (BlurNodeEntry) entryObj;
            e.bgNode.setPosition(0, 0, cellW, cellH);
            e.bgNode.setRenderEffect(null);
            return e.bgNode.beginRecording(cellW, cellH);
        }

        static void endBgRecordingSafe(Object entryObj) {
            try {
                ((BlurNodeEntry) entryObj).bgNode.endRecording();
            } catch (Throwable ignored) {}
        }

        static void setHasInternalBg(Object entryObj, boolean hasInternalBg) {
            ((BlurNodeEntry) entryObj).hasInternalBg = hasInternalBg;
        }

        static void drawBgNodeIfPresent(Canvas target, Object entryObj) {
            BlurNodeEntry e = (BlurNodeEntry) entryObj;
            if (e.hasInternalBg && e.bgNode.hasDisplayList()) {
                target.drawRenderNode(e.bgNode);
            }
        }

        static void drawContentNode(Canvas target, Object entryObj) {
            BlurNodeEntry e = (BlurNodeEntry) entryObj;
            if (e.contentNode.hasDisplayList()) {
                target.drawRenderNode(e.contentNode);
            }
        }

        static void clear() {
            ENTRIES.clear();
        }
    }

    private static void clearRehideTracking(View cell) {
        if (cell == null) return;
        REHIDE_PILL_RECTS.remove(cell);
        REHIDE_SYNC_HEIGHT.remove(cell);
        REHIDE_DRAWN_SIDE.remove(cell);
    }

    private static void syncRevealedSideButtonIfMoved(View cell) {
        if (cell == null) return;
        float[] drawn = REHIDE_DRAWN_SIDE.get(cell);
        if (drawn == null) return;
        float curX = invokeFloatMethod(cachedSideStartXMethod, cell, -1f);
        float curY = invokeFloatMethod(cachedSideStartYMethod, cell, -1f);
        if (Math.abs(curX - drawn[0]) > 1f || Math.abs(curY - drawn[1]) > 1f) {
            drawn[0] = curX;
            drawn[1] = curY;
            cell.postOnAnimation(cell::invalidate);
        }
    }

    private static void drawRevealedRehidePill(View cell, Canvas canvas) {
        Context ctx = cell.getContext();
        int w = cell.getWidth();
        int h = cell.getHeight();
        if (w <= 0 || h <= 0) return;

        boolean light = isLightThemeSafe();
        boolean rtl = Translator.isRtl();
        float size = dp(ctx, 32f);
        float radius = size / 2f;
        float hGap = dp(ctx, 10f);
        float vGap = dp(ctx, 8f);
        float edgePad = dp(ctx, 4f);

        int bgLeft = invokeIntMethod(cachedBgLeftMethod, cell, 0);
        int bgTop = invokeIntMethod(cachedBgTopMethod, cell, 0);
        int bgRight = invokeIntMethod(cachedBgRightMethod, cell, 0);
        int bgBottom = invokeIntMethod(cachedBgBottomMethod, cell, 0);
        float sideX = invokeFloatMethod(cachedSideStartXMethod, cell, -1f);
        float sideY = invokeFloatMethod(cachedSideStartYMethod, cell, -1f);

        // drawSideButton runs in parent dispatchDraw AFTER onDraw. Whenever a revealed cell
        // renders at a new height (e.g. just expanded from Compact), schedule one post-frame
        // resync so Frame 2 locks onto the fresh sideButtonStartX/Y even if sideX/Y held stale values.
        Integer syncedH = REHIDE_SYNC_HEIGHT.get(cell);
        boolean awaitingSideSync = syncedH == null || syncedH != h;
        if (awaitingSideSync) {
            REHIDE_SYNC_HEIGHT.put(cell, h);
            cell.postOnAnimation(cell::invalidate);
        }

        float[] drawnSide = REHIDE_DRAWN_SIDE.get(cell);
        if (drawnSide == null) {
            drawnSide = new float[]{sideX, sideY};
            REHIDE_DRAWN_SIDE.put(cell, drawnSide);
        } else {
            drawnSide[0] = sideX;
            drawnSide[1] = sideY;
        }

        float anchorBottom = (bgBottom > bgTop && bgBottom <= h) ? bgBottom : h;
        float anchorTop = (bgTop >= 0 && bgTop < anchorBottom) ? bgTop : 0f;

        float cx;
        float cy;
        boolean insideBubble = false;

        boolean hasNativeSideBtn = sideX > 0f && sideX + size <= w + dp(ctx, 2f) && sideY >= 0f && sideY < h;
        if (hasNativeSideBtn) {
            // Stack cleanly in the exact same column as Telegram's native Forward side button
            cx = sideX + radius;
            boolean staleTopSideY = awaitingSideSync
                    && (anchorBottom - anchorTop) > size * 2.5f
                    && sideY < anchorTop + size;
            if (staleTopSideY) {
                cy = Math.max(anchorTop + radius + edgePad, anchorBottom - edgePad - size - vGap - radius);
            } else {
                float aboveCy = sideY - vGap - radius;
                float minTopCy = Math.max(edgePad, bgTop) + radius;
                if (aboveCy >= minTopCy - dp(ctx, 2f)) {
                    cy = aboveCy;
                } else if (sideX + size * 2f + dp(ctx, 6f) <= w - edgePad) {
                    cx = sideX + size + dp(ctx, 6f) + radius;
                    cy = sideY + radius;
                } else if (sideX - size - dp(ctx, 6f) >= edgePad && bgLeft > sideX) {
                    cx = sideX - dp(ctx, 6f) - radius;
                    cy = sideY + radius;
                } else {
                    cy = Math.max(radius + edgePad, aboveCy);
                }
            }
        } else {
            cy = Math.max(anchorTop + radius + edgePad, anchorBottom - edgePad - radius);
            if (bgRight > 0 && w - bgRight >= size + hGap + edgePad) {
                // Incoming / channel message: native right side gutter
                cx = bgRight + hGap + radius;
            } else if (bgLeft >= size + hGap + edgePad) {
                // Outgoing message: mirrored left side gutter
                cx = bgLeft - hGap - radius;
            } else {
                // Edge-to-edge fallback: tuck unobtrusively inside top-end corner
                insideBubble = true;
                cx = rtl ? (dp(ctx, 14f) + radius) : (w - dp(ctx, 14f) - radius);
                cy = Math.max(dp(ctx, 8f), anchorTop + dp(ctx, 8f)) + radius;
            }
        }

        // Clamp safely inside cell bounds
        cx = Math.max(radius + edgePad, Math.min(w - radius - edgePad, cx));
        cy = Math.max(radius + edgePad, Math.min(h - radius - edgePad, cy));

        // Translucent circle matching Telegram's native Forward side button (chat_actionBackground)
        PILL_BG_PAINT.setStyle(Paint.Style.FILL);
        if (insideBubble) {
            PILL_BG_PAINT.setColor(Color.argb(128, 0, 0, 0));
        } else {
            PILL_BG_PAINT.setColor(light ? Color.argb(66, 0, 0, 0) : Color.argb(104, 0, 0, 0));
        }

        RectF rect = REHIDE_PILL_RECTS.get(cell);
        if (rect == null) {
            rect = new RectF();
            REHIDE_PILL_RECTS.put(cell, rect);
        }
        rect.set(cx - radius, cy - radius, cx + radius, cy + radius);
        canvas.drawCircle(cx, cy, radius, PILL_BG_PAINT);

        drawEyeOffIcon(ctx, canvas, cx, cy);
    }

    /**
     * Draws a crisp native-style white eye-off (hide) vector icon centered at {@code (cx, cy)}.
     */
    private static void drawEyeOffIcon(Context ctx, Canvas canvas, float cx, float cy) {
        drawEyeOffIcon(ctx, canvas, cx, cy, 1f, Color.WHITE);
    }

    private static void drawEyeOffIcon(Context ctx, Canvas canvas, float cx, float cy, float scale, int color) {
        float halfW = dpf(ctx, 7.8f * scale);
        float ctrlY = dpf(ctx, 6.2f * scale);
        float pupilR = dpf(ctx, 2.2f * scale);
        float slashR = dpf(ctx, 6.2f * scale);

        EYE_ICON_PAINT.setStyle(Paint.Style.STROKE);
        EYE_ICON_PAINT.setColor(color);
        EYE_ICON_PAINT.setStrokeWidth(Math.max(1.35f, dpf(ctx, 1.75f * scale)));
        EYE_ICON_PAINT.setStrokeCap(Paint.Cap.ROUND);
        EYE_ICON_PAINT.setStrokeJoin(Paint.Join.ROUND);

        // Eye contour (almond shape)
        EYE_PATH.reset();
        EYE_PATH.moveTo(cx - halfW, cy);
        EYE_PATH.quadTo(cx, cy - ctrlY, cx + halfW, cy);
        EYE_PATH.quadTo(cx, cy + ctrlY, cx - halfW, cy);
        canvas.drawPath(EYE_PATH, EYE_ICON_PAINT);

        // Center pupil
        canvas.drawCircle(cx, cy, pupilR, EYE_ICON_PAINT);

        // Diagonal hide slash
        canvas.drawLine(cx - slashR, cy - slashR, cx + slashR, cy + slashR, EYE_ICON_PAINT);
    }

    private static boolean isInsideRehideHitBox(Context ctx, RectF pillRect, float x, float y) {
        float slop = dp(ctx, 8f);
        return x >= pillRect.left - slop && x <= pillRect.right + slop
                && y >= pillRect.top - slop && y <= pillRect.bottom + slop;
    }

    private static String formatShortReason(MatchResult result) {
        if (result == null) return null;
        if (result.kind == MatchKind.BLOCKED_USER) {
            return Translator.get(Keys.FilterReasonBlocked);
        }
        if (result.kind == MatchKind.SHADOW_BAN) {
            return Translator.get(Keys.FilterReasonShadowBan)
                    + (result.reason != null && !result.reason.isEmpty() ? ": " + result.reason : "");
        }
        if (result.reason != null && !result.reason.isEmpty()) {
            return result.reason;
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // 2. DialogCell: Chat List last-message preview masking
    // -------------------------------------------------------------------------

    private static void hookDialogCell() {
        Class<?> dlgCls = ClassLoad.getClass(ClassNames.DIALOG_CELL, Utils.classLoader, false);
        if (dlgCls == null) return;
        resolveDialogCellAccessors(dlgCls);
        if (cachedDialogCellBuildLayout == null || cachedDialogCellMsgField == null) return;

        HMethod.hookMethod(cachedDialogCellBuildLayout, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                try {
                    View cell = (View) param.thisObject;
                    LIVE_DIALOG_CELLS.put(cell, Boolean.TRUE);
                    State st = MessageFilterConfig.getState();
                    if (!isRuntimeActive(st) || !st.maskChatListPreview) return;

                    Object msgObj = cachedDialogCellMsgField.get(cell);
                    if (msgObj == null) return;

                    MessageSnapshot snap = MessageSnapshotExtractor.fromMessageObject(msgObj, null);
                    if (snap == null) return;

                    MatchResult res = MessageFilterEngine.evaluateCached(snap);
                    if (!res.isMatched()) return;

                    SpannableString masked = new SpannableString(Translator.get(Keys.FilterMaskedPreview));
                    masked.setSpan(new StyleSpan(Typeface.ITALIC), 0, masked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

                    DialogMaskBackup backup = new DialogMaskBackup(msgObj);
                    ACTIVE_DIALOG_MASK.set(backup);
                    for (Field f : MessageSnapshotExtractor.getCharSequenceFields(msgObj.getClass())) {
                        Object val = f.get(msgObj);
                        if (val instanceof CharSequence && ((CharSequence) val).length() > 0) {
                            backup.swappedFields.add(f);
                            backup.origValues.add(val);
                            f.set(msgObj, masked);
                        }
                    }
                    // Also temporarily swap messageOwner.message if non-empty
                    String moFieldName = Obfuscate.getFieldName("MessageObject", "messageOwner");
                    Field moF = ReflectHelper.findFieldIfExists(msgObj.getClass(), moFieldName);
                    if (moF != null) {
                        moF.setAccessible(true);
                        Object tlMsg = moF.get(msgObj);
                        if (tlMsg != null) {
                            String msgFieldName = Obfuscate.getFieldName("TLRPC$Message", "message");
                            Field mf = ReflectHelper.findFieldIfExists(tlMsg.getClass(), msgFieldName);
                            if (mf == null) mf = ReflectHelper.findFieldIfExists(tlMsg.getClass(), "message");
                            if (mf != null && mf.getType() == String.class) {
                                mf.setAccessible(true);
                                Object origStr = mf.get(tlMsg);
                                if (origStr instanceof String && !((String) origStr).isEmpty()) {
                                    backup.tlMessage = tlMsg;
                                    backup.tlMsgField = mf;
                                    backup.origTlMsg = origStr;
                                    mf.set(tlMsg, masked.toString());
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                DialogMaskBackup backup = ACTIVE_DIALOG_MASK.get();
                if (backup != null) {
                    ACTIVE_DIALOG_MASK.remove();
                    backup.restore();
                }
            }
        });
    }

    // -------------------------------------------------------------------------
    // 3. DownloadController: Block media auto-download on filtered messages
    // -------------------------------------------------------------------------

    private static void hookDownloadController() {
        Class<?> dlCls = ClassLoad.getClass(ClassNames.DOWNLOAD_CONTROLLER, Utils.classLoader, false);
        if (dlCls == null) return;
        Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
        Class<?> tlMsgCls = ClassLoad.getClass(ClassNames.MESSAGE, Utils.classLoader, false);

        if (msgObjCls != null) {
            String mObjName = Obfuscate.getMethodName("DownloadController", "canDownloadMediaObj");
            Method mObj = ReflectHelper.findMethodExactIfExists(dlCls, mObjName, msgObjCls);
            if (mObj == null) {
                mObj = ReflectHelper.findMethodExactIfExists(dlCls, "canDownloadMedia", msgObjCls);
            }
            if (mObj != null) {
                HMethod.hookMethod(mObj, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            State st = MessageFilterConfig.getState();
                            if (!isRuntimeActive(st) || !st.blockMediaAutoDownload) return;
                            Object mo = param.args != null && param.args.length > 0 ? param.args[0] : null;
                            if (mo == null) return;
                            MessageSnapshot snap = MessageSnapshotExtractor.fromMessageObject(mo, null);
                            if (snap != null && MessageFilterEngine.evaluateCached(snap).isMatched()) {
                                param.setResult(Boolean.FALSE);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        }

        if (tlMsgCls != null) {
            String mMsgName = Obfuscate.getMethodName("DownloadController", "canDownloadMediaMsg");
            Method mMsg = ReflectHelper.findMethodExactIfExists(dlCls, mMsgName, tlMsgCls);
            if (mMsg == null) {
                mMsg = ReflectHelper.findMethodExactIfExists(dlCls, "canDownloadMedia", tlMsgCls);
            }
            if (mMsg != null) {
                HMethod.hookMethod(mMsg, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            State st = MessageFilterConfig.getState();
                            if (!isRuntimeActive(st) || !st.blockMediaAutoDownload) return;
                            Object tlMsg = param.args != null && param.args.length > 0 ? param.args[0] : null;
                            if (tlMsg == null) return;
                            MessageSnapshot snap = MessageSnapshotExtractor.fromTlMessage(tlMsg);
                            if (snap != null && MessageFilterEngine.evaluateCached(snap).isMatched()) {
                                param.setResult(0);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4. NotificationsController: Suppress notifications for filtered messages
    // -------------------------------------------------------------------------

    private static void hookNotificationsController() {
        Class<?> ncCls = ClassLoad.getClass(ClassNames.NOTIFICATIONS_CONTROLLER, Utils.classLoader, false);
        if (ncCls == null) return;
        String mName = Obfuscate.getMethodName("NotificationsController", "processNewMessages");
        Method m = ReflectHelper.findMethodExactIfExists(
                ncCls, mName, ArrayList.class, boolean.class, boolean.class, java.util.concurrent.CountDownLatch.class);
        if (m == null && !"processNewMessages".equals(mName)) {
            m = ReflectHelper.findMethodExactIfExists(
                    ncCls, "processNewMessages", ArrayList.class, boolean.class, boolean.class, java.util.concurrent.CountDownLatch.class);
        }
        if (m == null) return;

        HMethod.hookMethod(m, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                try {
                    State st = MessageFilterConfig.getState();
                    if (!isRuntimeActive(st) || !st.suppressNotifications) return;
                    if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof ArrayList)) return;
                    ArrayList<?> list = (ArrayList<?>) param.args[0];
                    if (list.isEmpty()) return;

                    ArrayList<Object> kept = null;
                    for (int i = 0; i < list.size(); i++) {
                        Object item = list.get(i);
                        MessageSnapshot snap = MessageSnapshotExtractor.fromMessageObject(item, null);
                        boolean filtered = snap != null && MessageFilterEngine.evaluateCached(snap).isMatched();
                        if (filtered) {
                            if (kept == null) {
                                kept = new ArrayList<>(list.size());
                                for (int j = 0; j < i; j++) {
                                    kept.add(list.get(j));
                                }
                            }
                        } else if (kept != null) {
                            kept.add(item);
                        }
                    }
                    if (kept != null) {
                        if (kept.isEmpty()) {
                            // Count down latch if caller waits on it before skipping
                            if (param.args.length >= 4 && param.args[3] instanceof java.util.concurrent.CountDownLatch) {
                                ((java.util.concurrent.CountDownLatch) param.args[3]).countDown();
                            }
                            param.setResult(null);
                        } else {
                            param.args[0] = kept;
                        }
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    // -------------------------------------------------------------------------
    // 5. ChatActivity: Message context menu ("Filter...") & 3-dot header ("Message Filters")
    // -------------------------------------------------------------------------

    private static void hookChatActivityMenus() {
        Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
        if (chatCls == null) return;

        // 5a. Message tap/long-press context menu
        String fillMenuName = Obfuscate.getMethodName("ChatActivity", "fillMessageMenu");
        if (fillMenuName != null) {
            XposedCompat.hookAllMethods(chatCls, fillMenuName, new BaseMethodHook() {
                @Override
                @SuppressWarnings("unchecked")
                protected void afterMethod(MethodHookParam param) {
                    try {
                        if (!isFeatureEnabled()) return;
                        Object rawMsgObj = extractSelectedMessageObject(param);
                        if (rawMsgObj == null) return;
                        MessageSnapshot snap = MessageSnapshotExtractor.fromMessageObject(rawMsgObj, null);
                        if (snap == null) return;

                        List<ArrayList<?>> allLists = new ArrayList<>();
                        if (param.args != null) {
                            for (Object arg : param.args) {
                                if (arg instanceof ArrayList) allLists.add((ArrayList<?>) arg);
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
                        if (options == null || options.contains(OPTION_FILTER_MESSAGE)) return;

                        lastMenuSnapshot = snap;
                        lastMenuChatTitle = MessageSnapshotExtractor.resolveLocalPeerTitle(snap.dialogId);

                        items.add(Translator.get(Keys.FilterMessageAction));
                        options.add(OPTION_FILTER_MESSAGE);
                        if (icons != null) {
                            int iconRes = resolveFilterIconResId();
                            icons.add(iconRes);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        }

        String processOptName = Obfuscate.getMethodName("ChatActivity", "processSelectedOption");
        if (processOptName != null) {
            XposedCompat.hookAllMethods(chatCls, processOptName, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer)) {
                            return;
                        }
                        if ((Integer) param.args[0] != OPTION_FILTER_MESSAGE) return;
                        param.setResult(null);

                        MessageSnapshot snap = lastMenuSnapshot;
                        String title = lastMenuChatTitle;
                        if (snap == null) {
                            Object sel = new ChatActivity(param.thisObject).getSelectedObject().getMessageObject();
                            snap = MessageSnapshotExtractor.fromMessageObject(sel, null);
                            if (snap != null) {
                                title = MessageSnapshotExtractor.resolveLocalPeerTitle(snap.dialogId);
                            }
                        }
                        Activity act = Utils.getCurrentActivity();
                        if (act != null && !act.isFinishing() && snap != null) {
                            MessageFilterSheet.showForMessage(act, snap, title, MessageFilterHooks::refreshVisibleViews);
                        }
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }
            });
        }

        // 5b. Chat 3-dot overflow menu ("Message Filters")
        String createViewName = Obfuscate.getMethodName("ChatActivity", "createView");
        Method createViewMethod = ReflectHelper.findMethodInHierarchy(chatCls, createViewName, Context.class);
        if (createViewMethod != null) {
            HMethod.hookMethod(createViewMethod, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    try {
                        if (param.thisObject != null) {
                            getOrCreateFeedState(param.thisObject);
                        }
                        if (!isFeatureEnabled()) return;
                        ChatActivity chat = new ChatActivity(param.thisObject);
                        ActionBarMenuItem headerItem = chat.getHeaderItem();
                        if (headerItem.getActionBarMenuItem() != null) {
                            headerItem.lazilyAddSubItem(
                                    ID_CHAT_MENU_FILTERS,
                                    resolveFilterIconResId(),
                                    Translator.get(Keys.MessageFilters));
                        }
                        Object actionBar = chat.getActionBar();
                        if (actionBar == null) return;
                        String cbField = Obfuscate.getFieldName("ActionBar", "actionBarMenuOnItemClick");
                        if (ReflectHelper.findFieldIfExists(actionBar.getClass(), cbField) == null) return;
                        Object listener = ReflectHelper.getObjectField(actionBar, cbField);
                        if (listener != null) {
                            hookHeaderMenuClick(listener.getClass());
                        }
                    } catch (Throwable ignored) {}
                }
            });
        }
    }

    private static void hookHeaderMenuClick(Class<?> listenerCls) {
        if (listenerCls == null || !HOOKED_HEADER_CLICK_CLASSES.add(listenerCls)) return;
        String onItemClickName = Obfuscate.getMethodName("ActionBar$ActionBarMenuOnItemClick", "onItemClick");
        Method m = ReflectHelper.findMethodExactIfExists(listenerCls, onItemClickName, int.class);
        if (m == null) {
            HOOKED_HEADER_CLICK_CLASSES.remove(listenerCls);
            return;
        }
        HMethod.hookMethod(m, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                try {
                    if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer)) return;
                    if ((Integer) param.args[0] != ID_CHAT_MENU_FILTERS) return;
                    param.setResult(null);

                    Object outerChat = resolveOuterChatActivity(param.thisObject);
                    long dialogId = extractChatActivityDialogId(outerChat);
                    String title = dialogId != 0L ? MessageSnapshotExtractor.resolveLocalPeerTitle(dialogId) : null;
                    Activity act = Utils.getCurrentActivity();
                    if (act != null && !act.isFinishing()) {
                        MessageFilterSheet.showForChat(act, dialogId, title, MessageFilterHooks::refreshVisibleViews);
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        });
    }

    // -------------------------------------------------------------------------
    // Reflection utilities
    // -------------------------------------------------------------------------

    private static void resolveChatCellAccessors(Class<?> cellCls) {
        if (chatCellFieldsScanned) return;
        chatCellFieldsScanned = true;
        String grpFieldName = Obfuscate.getFieldName("ChatMessageCell", "currentMessagesGroup");
        Field gf = ReflectHelper.findFieldIfExists(cellCls, grpFieldName);
        if (gf == null && !"currentMessagesGroup".equals(grpFieldName)) {
            gf = ReflectHelper.findFieldIfExists(cellCls, "currentMessagesGroup");
        }
        if (gf != null) {
            gf.setAccessible(true);
            cachedGroupField = gf;
        }
        cachedBgLeftMethod = findZeroArgMethod(cellCls, "getBackgroundDrawableLeft", int.class);
        cachedBgTopMethod = findZeroArgMethod(cellCls, "getBackgroundDrawableTop", int.class);
        cachedBgRightMethod = findZeroArgMethod(cellCls, "getBackgroundDrawableRight", int.class);
        cachedBgBottomMethod = findZeroArgMethod(cellCls, "getBackgroundDrawableBottom", int.class);
        cachedSideStartXMethod = findZeroArgMethod(cellCls, "getSideButtonStartX", float.class);
        cachedSideStartYMethod = findZeroArgMethod(cellCls, "getSideButtonStartY", float.class);
    }

    private static Method findZeroArgMethod(Class<?> cls, String name, Class<?> retType) {
        Method m = ReflectHelper.findMethodInHierarchy(cls, name);
        if (m != null && m.getReturnType() == retType) {
            m.setAccessible(true);
            return m;
        }
        return null;
    }

    private static int invokeIntMethod(Method m, Object target, int def) {
        if (m == null || target == null) return def;
        try {
            Object v = m.invoke(target);
            return v instanceof Integer ? (Integer) v : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static float invokeFloatMethod(Method m, Object target, float def) {
        if (m == null || target == null) return def;
        try {
            Object v = m.invoke(target);
            return v instanceof Float ? (Float) v : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static void resolveDialogCellAccessors(Class<?> dlgCls) {
        if (dialogCellScanned) return;
        dialogCellScanned = true;
        String msgFld = Obfuscate.getFieldName("DialogCell", "message");
        Field f = ReflectHelper.findFieldIfExists(dlgCls, msgFld);
        if (f == null && !"message".equals(msgFld)) {
            f = ReflectHelper.findFieldIfExists(dlgCls, "message");
        }
        if (f != null) {
            f.setAccessible(true);
            cachedDialogCellMsgField = f;
        }
        String buildName = Obfuscate.getMethodName("DialogCell", "buildLayout");
        Method m = ReflectHelper.findMethodInHierarchy(dlgCls, buildName);
        if (m == null && !"buildLayout".equals(buildName)) {
            m = ReflectHelper.findMethodInHierarchy(dlgCls, "buildLayout");
        }
        if (m != null) {
            m.setAccessible(true);
            cachedDialogCellBuildLayout = m;
        }
    }

    private static Object getCellMessageObject(View cell) {
        return MessageBubblePipeline.getCellMessageObject(cell);
    }

    private static Object getCellGroup(View cell) {
        Field f = cachedGroupField;
        if (f == null) return null;
        try {
            return f.get(cell);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object extractSelectedMessageObject(BaseMethodHook.MethodHookParam param) {
        Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
        if (param.args != null && msgObjCls != null) {
            for (Object arg : param.args) {
                if (arg != null && msgObjCls.isInstance(arg)) return arg;
            }
        }
        try {
            return new ChatActivity(param.thisObject).getSelectedObject().getMessageObject();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object resolveOuterChatActivity(Object listener) {
        if (listener == null) return null;
        Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
        if (chatCls == null) return null;
        for (Class<?> c = listener.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (chatCls.isAssignableFrom(f.getType())) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(listener);
                        if (v != null) return v;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static long extractChatActivityDialogId(Object chatActivity) {
        if (chatActivity == null) return 0L;
        try {
            // 1. Unobfuscated forks: getDialogId() / dialog_id
            Method getDialogId = ReflectHelper.findMethodInHierarchy(chatActivity.getClass(), "getDialogId");
            if (getDialogId != null && getDialogId.getReturnType() == long.class) {
                getDialogId.setAccessible(true);
                Object r = getDialogId.invoke(chatActivity);
                if (r instanceof Long && (Long) r != 0L) return (Long) r;
            }
            Field f = ReflectHelper.findFieldIfExists(chatActivity.getClass(), "dialog_id");
            if (f != null && f.getType() == long.class) {
                f.setAccessible(true);
                long v = f.getLong(chatActivity);
                if (v != 0L) return v;
            }

            // 2. R8-safe: BaseFragment#arguments is always android.os.Bundle with stable String keys
            Field cached = cachedFragmentArgsBundleField;
            if (cached != null) {
                Object bObj = cached.get(chatActivity);
                long did = extractDialogIdFromBundle(bObj);
                if (did != 0L) return did;
            }
            for (Class<?> c = chatActivity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field cand : c.getDeclaredFields()) {
                    if (Modifier.isStatic(cand.getModifiers()) || cand.getType() != android.os.Bundle.class) {
                        continue;
                    }
                    cand.setAccessible(true);
                    Object bObj = cand.get(chatActivity);
                    long did = extractDialogIdFromBundle(bObj);
                    if (did != 0L) {
                        if (!fragmentArgsScanned) {
                            fragmentArgsScanned = true;
                            cachedFragmentArgsBundleField = cand;
                        }
                        return did;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static long extractDialogIdFromBundle(Object bundleObj) {
        if (!(bundleObj instanceof android.os.Bundle)) return 0L;
        android.os.Bundle b = (android.os.Bundle) bundleObj;
        long did = readBundleLong(b, "dialog_id");
        if (did != 0L) return did;
        long uid = readBundleLong(b, "user_id");
        if (uid > 0L) return uid;
        long cid = readBundleLong(b, "chat_id");
        if (cid > 0L) return -cid;
        long encId = readBundleLong(b, "enc_id");
        if (encId != 0L) return 0x4000000000000000L | (encId & 0xFFFFFFFFL);
        return 0L;
    }

    @SuppressWarnings("deprecation")
    private static long readBundleLong(android.os.Bundle b, String key) {
        if (b == null || !b.containsKey(key)) return 0L;
        Object v = b.get(key);
        return v instanceof Number ? ((Number) v).longValue() : 0L;
    }

    private static Object firstNonNull(List<?> list) {
        if (list == null) return null;
        for (Object o : list) {
            if (o != null) return o;
        }
        return null;
    }

    private static boolean hasResourceId(List<Integer> list) {
        if (list == null) return false;
        for (Integer v : list) {
            if (v != null && (v & 0xFF000000) == 0x7F000000) return true;
        }
        return false;
    }

    private static int resolveFilterIconResId() {
        for (String name : new String[]{"msg_block", "msg_block2", "msg_clear", "msg_settings"}) {
            int res = SettingsIconResolver.resolveDrawableId(name);
            if (res != 0) return res;
        }
        return 0;
    }

    private static boolean isLightThemeSafe() {
        return MessageBubblePipeline.isLightThemeSafe();
    }

    private static int dp(Context ctx, float v) {
        return MessageBubblePipeline.dp(ctx, v);
    }

    private static float dpf(Context ctx, float v) {
        return MessageBubblePipeline.dpf(ctx, v);
    }

    private static float sp(Context ctx, float v) {
        return v * ctx.getResources().getDisplayMetrics().scaledDensity;
    }
}
