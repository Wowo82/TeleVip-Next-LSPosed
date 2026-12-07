package com.magiii.televipnext.features.connections;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.settings.ui.ProxyScraperSheet;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.RequestDelegate;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adds two one-tap rows directly below "Use Proxy" in Telegram's Proxy Settings
 * ({@code ProxyListActivity}):
 * <ol>
 *   <li><b>Scrape Proxies</b>: fetches fresh MTProto proxies directly via Telegram's native
 *       MTProto API ({@code contacts.resolveUsername} + {@code messages.getHistory}) from the
 *       public channel(s) configured in {@link ProxyScraperConfig} (supports round-robin or
 *       sequential selection, configurable max count, persisted peer cache, per-channel
 *       timeouts, and auto-pruning of dead/non-proxy channels; long-press opens
 *       {@link ProxyScraperSheet}).</li>
 *   <li><b>Remove Dead Proxies</b>: shows a live count of checked-unavailable proxies and removes
 *       only dead entries in one tap while keeping all working proxies and {@code currentProxy}.</li>
 * </ol>
 */
public final class ProxyScraper {

    public static final String DEFAULT_CHANNEL_USERNAME = ProxyScraperConfig.DEFAULT_CHANNEL_USERNAME;
    public static final int HISTORY_LIMIT = 20;
    public static final int MAX_HISTORY_LIMIT = 35;
    public static final int MAX_IMPORT_PER_SCRAPE = ProxyScraperConfig.DEFAULT_MAX_COUNT;
    public static final int MAX_SOURCE_CHANNELS = ProxyScraperConfig.MAX_SOURCE_CHANNELS;

    private static final int INJECTED_ROW_COUNT = 2;
    private static final int MAX_CONCURRENT_CHANNELS = 3;
    private static final long SCRAPE_STABLE_ID = 0x54565052L;
    private static final long CLEAN_DEAD_STABLE_ID = 0x54565053L;
    private static final int TAG_INJECTED_ROW = 0x54565052;
    private static final String ROW_KIND_SCRAPE = "scrape";
    private static final String ROW_KIND_CLEAN_DEAD = "clean_dead";
    private static final long REQUEST_TIMEOUT_MS = 12_000L;
    private static final long PER_CHANNEL_TIMEOUT_MS = 8_000L;
    private static final long MAX_SESSION_TIMEOUT_MS = 35_000L;
    private static final int MAX_WALK_DEPTH = 7;
    private static final int MAX_WALK_ELEMENTS = 64;

    private static final Pattern PROXY_LINK_PATTERN = Pattern.compile(
            "(?:tg://proxy|https?://(?:t|telegram)\\.me/proxy)\\?[^\"'<>\\s]+",
            Pattern.CASE_INSENSITIVE);

    private static final Map<Object, ActivityState> ACTIVITY_STATES =
            Collections.synchronizedMap(new WeakHashMap<>());
    // WeakReference values prevent WeakHashMap strong-value cycles between adapter and activity
    private static final Map<Object, WeakReference<Object>> ADAPTER_TO_ACTIVITY =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Class<?>> HOOKED_ADAPTER_CLASSES =
            Collections.synchronizedSet(new HashSet<>());
    private static final Map<Class<?>, AdapterMethods> ADAPTER_METHOD_CACHE =
            Collections.synchronizedMap(new HashMap<>());
    private static final Map<String, ResolvedChannel> CHANNEL_CACHE =
            new ConcurrentHashMap<>();
    private static final ThreadLocal<Integer> UPDATE_ROWS_DEPTH =
            ThreadLocal.withInitial(() -> 0);

    private static volatile boolean initialized = false;
    private static volatile Method cachedUpdateRowsMethod;
    private static volatile List<Field> cachedRowFields;
    private static volatile Field cachedUseProxyRowField;
    private static volatile Field cachedProxyAddRowField;

    private ProxyScraper() {}

    public static final class ScrapedProxy {
        public final String server;
        public final int port;
        public final String secret;
        public final String canonicalUrl;

        public ScrapedProxy(String server, int port, String secret) {
            this.server = server;
            this.port = port;
            this.secret = secret;
            this.canonicalUrl = "https://t.me/proxy?server=" + percentEncode(server)
                    + "&port=" + port + "&secret=" + percentEncode(secret);
        }

        public String dedupKey() {
            return server.toLowerCase(Locale.US) + ":" + port + ":" + secret;
        }
    }

    public enum VerifyStatus {
        OK,
        NOT_FOUND,
        NO_PROXIES,
        NETWORK_ERROR
    }

    public static final class ChannelVerifyResult {
        public final String username;
        public final VerifyStatus status;
        public final int proxyCount;

        public ChannelVerifyResult(String username, VerifyStatus status, int proxyCount) {
            this.username = username;
            this.status = status;
            this.proxyCount = proxyCount;
        }
    }

    public interface VerifyHandle {
        void cancel();
    }

    public interface ChannelVerifyCallback {
        void onResult(ChannelVerifyResult result);
    }

    private static final class ResolvedChannel {
        final long channelId;
        final long accessHash;
        final String canonicalUsername;

        ResolvedChannel(long channelId, long accessHash, String canonicalUsername) {
            this.channelId = channelId;
            this.accessHash = accessHash;
            this.canonicalUsername = canonicalUsername;
        }
    }

    private static final class ActivityState {
        volatile int useProxyRow = 0;
        volatile int scrapeRow = -1;
        volatile int cleanDeadRow = -1;
        volatile boolean scraping = false;
        volatile String scrapingLabel = null;
        volatile int lastDeadCount = -1;
        volatile Integer primaryTextColor = null;
        volatile WeakReference<Object> listAdapterRef;
        volatile WeakReference<Object> listViewRef;

        Object getListAdapter() {
            WeakReference<Object> r = listAdapterRef;
            return r != null ? r.get() : null;
        }

        void setListAdapter(Object adapter) {
            listAdapterRef = adapter != null ? new WeakReference<>(adapter) : null;
        }

        Object getListView() {
            WeakReference<Object> r = listViewRef;
            return r != null ? r.get() : null;
        }

        void setListView(Object view) {
            listViewRef = view != null ? new WeakReference<>(view) : null;
        }
    }

    private static final class ScrapeSession {
        final int account;
        final long userId;
        final Object connMgr;
        final WeakReference<Object> activityRef;
        final ActivityState state;
        final List<String> channels;
        final int maxCount;
        final int fetchMode;
        final int maxConcurrency;
        final int perChannelLimit;
        final Set<String> existingProxyKeys;
        final List<List<ScrapedProxy>> perChannelResults;
        final Set<String> freshSeenKeys = new HashSet<>();
        final List<String> deadChannels = new ArrayList<>();
        final Set<Integer> activeReqIds = new HashSet<>();
        final Object lock = new Object();
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final AtomicBoolean completed = new AtomicBoolean(false);
        final AtomicInteger succeededChannels = new AtomicInteger(0);
        final Runnable timeoutTask;
        int nextChannelIndex = 0;
        int inFlightCount = 0;
        int settledCount = 0;
        int totalExtractedCount = 0;

        ScrapeSession(
                int account,
                long userId,
                Object connMgr,
                Object activity,
                ActivityState state,
                List<String> channels,
                Set<String> existingProxyKeys,
                int maxCount,
                int fetchMode) {
            this.account = account;
            this.userId = userId;
            this.connMgr = connMgr;
            this.activityRef = new WeakReference<>(activity);
            this.state = state;
            this.channels = channels;
            this.existingProxyKeys = existingProxyKeys != null ? existingProxyKeys : Collections.emptySet();
            this.maxCount = ProxyScraperConfig.sanitizeMaxCount(maxCount);
            this.fetchMode = ProxyScraperConfig.sanitizeFetchMode(fetchMode);
            this.maxConcurrency = (this.fetchMode == ProxyScraperConfig.MODE_SEQUENTIAL || channels.size() <= 1)
                    ? 1
                    : Math.min(MAX_CONCURRENT_CHANNELS, channels.size());
            if (channels.size() <= 1 || this.fetchMode == ProxyScraperConfig.MODE_SEQUENTIAL) {
                this.perChannelLimit = Math.min(MAX_HISTORY_LIMIT, Math.max(HISTORY_LIMIT, this.maxCount));
            } else {
                int share = (this.maxCount + channels.size() - 1) / channels.size() + 6;
                this.perChannelLimit = Math.max(10, Math.min(30, share));
            }
            this.perChannelResults = new ArrayList<>(channels.size());
            for (int i = 0; i < channels.size(); i++) {
                this.perChannelResults.add(Collections.emptyList());
            }
            this.timeoutTask = () -> {
                if (!completed.compareAndSet(false, true)) return;
                cancelAllActiveRequests();
                finishOnMain();
            };
        }

        void trackRequest(int reqId) {
            if (reqId <= 0) return;
            synchronized (lock) {
                if (completed.get()) {
                    cancelMtprotoRequest(connMgr, reqId);
                } else {
                    activeReqIds.add(reqId);
                }
            }
        }

        void untrackRequest(int reqId) {
            if (reqId <= 0) return;
            synchronized (lock) {
                activeReqIds.remove(reqId);
            }
        }

        private void cancelAllActiveRequests() {
            List<Integer> ids;
            synchronized (lock) {
                ids = new ArrayList<>(activeReqIds);
                activeReqIds.clear();
            }
            for (int id : ids) {
                cancelMtprotoRequest(connMgr, id);
            }
        }

        void updateProgress() {
            int done;
            synchronized (lock) {
                done = settledCount;
            }
            if (channels.size() > 1) {
                int shown = Math.min(channels.size(), done + 1);
                state.scrapingLabel = Translator.get(Keys.ProxyScraperFetching)
                        + " (" + shown + "/" + channels.size() + ")";
            } else {
                state.scrapingLabel = Translator.get(Keys.ProxyScraperFetching);
            }
            mainHandler.post(() -> refreshRowUi(state, state.scrapeRow));
        }

        void dispatchMore() {
            List<Integer> toStart = new ArrayList<>();
            boolean shouldFinish = false;
            synchronized (lock) {
                if (completed.get()) return;
                while (inFlightCount < maxConcurrency && nextChannelIndex < channels.size()) {
                    if (fetchMode == ProxyScraperConfig.MODE_SEQUENTIAL && freshSeenKeys.size() >= maxCount) {
                        break;
                    }
                    toStart.add(nextChannelIndex++);
                    inFlightCount++;
                }
                if (inFlightCount == 0) {
                    shouldFinish = true;
                }
            }
            if (shouldFinish) {
                finish();
                return;
            }
            updateProgress();
            for (int idx : toStart) {
                startChannelScrapeTask(this, idx);
            }
        }

        void onChannelSettled(int index, List<ScrapedProxy> scraped, boolean succeeded, boolean markDead) {
            if (completed.get()) return;
            synchronized (lock) {
                if (succeeded) {
                    succeededChannels.incrementAndGet();
                }
                if (markDead && index >= 0 && index < channels.size()) {
                    deadChannels.add(channels.get(index));
                }
                if (scraped != null && !scraped.isEmpty()) {
                    perChannelResults.set(index, scraped);
                    totalExtractedCount += scraped.size();
                    for (ScrapedProxy sp : scraped) {
                        String key = sp.dedupKey();
                        if (!existingProxyKeys.contains(key)) {
                            freshSeenKeys.add(key);
                        }
                    }
                }
                inFlightCount = Math.max(0, inFlightCount - 1);
                settledCount++;
            }
            dispatchMore();
        }

        void finish() {
            mainHandler.post(() -> {
                if (!completed.compareAndSet(false, true)) return;
                mainHandler.removeCallbacks(timeoutTask);
                cancelAllActiveRequests();
                finishOnMain();
            });
        }

        private void finishOnMain() {
            state.scraping = false;
            state.scrapingLabel = null;
            Context ctx = resolveToastContext(state);

            List<List<ScrapedProxy>> resultsSnapshot;
            List<String> deadSnapshot;
            int extractedTotal;
            synchronized (lock) {
                resultsSnapshot = new ArrayList<>(perChannelResults);
                deadSnapshot = new ArrayList<>(deadChannels);
                extractedTotal = totalExtractedCount;
            }

            int pruned = 0;
            if (!deadSnapshot.isEmpty()) {
                ProxyScraperConfig.PruneResult pruneRes = ProxyScraperConfig.pruneChannels(deadSnapshot);
                pruned = pruneRes.removedCount;
                for (String dead : deadSnapshot) {
                    evictCachedChannel(userId, dead);
                }
            }
            String prunedSuffix = pruned > 0
                    ? " \u00B7 " + String.format(Locale.getDefault(), Translator.get(Keys.ProxyScraperChannelsPruned), pruned)
                    : "";

            List<ScrapedProxy> selected = selectProxies(resultsSnapshot, existingProxyKeys, maxCount, fetchMode);

            if (succeededChannels.get() == 0 && extractedTotal == 0) {
                refreshRowUi(state, state.scrapeRow);
                String msg = pruned > 0
                        ? String.format(Locale.getDefault(), Translator.get(Keys.ProxyScraperChannelsPruned), pruned)
                        : Translator.get(Keys.ProxyScraperFailed);
                showToast(ctx, msg);
                return;
            }
            if (extractedTotal == 0) {
                refreshRowUi(state, state.scrapeRow);
                String msg = pruned > 0
                        ? String.format(Locale.getDefault(), Translator.get(Keys.ProxyScraperChannelsPruned), pruned)
                        : Translator.get(Keys.ProxyScraperEmpty);
                showToast(ctx, msg);
                return;
            }
            if (selected.isEmpty()) {
                refreshRowUi(state, state.scrapeRow);
                showToast(ctx, Translator.get(Keys.ProxyScraperUpToDate) + prunedSuffix);
                return;
            }

            int added = addProxiesToSharedConfig(selected);
            Object act = activityRef.get();
            Object lv = state.getListView();
            if (act != null && lv instanceof View && ((View) lv).isAttachedToWindow()) {
                refreshProxyListActivity(act, state);
            } else {
                refreshRowUi(state, state.scrapeRow);
            }

            String baseToast = added > 0
                    ? String.format(Locale.getDefault(), Translator.get(Keys.ProxyScraperAdded), added)
                    : Translator.get(Keys.ProxyScraperUpToDate);
            showToast(ctx, baseToast + prunedSuffix);
        }
    }

    private static final class ChannelTask {
        final ScrapeSession session;
        final int index;
        final String username;
        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicInteger currentReqId = new AtomicInteger(0);
        final Runnable timeoutRunnable;

        ChannelTask(ScrapeSession session, int index, String username) {
            this.session = session;
            this.index = index;
            this.username = username;
            this.timeoutRunnable = () -> {
                if (!done.compareAndSet(false, true)) return;
                int id = currentReqId.getAndSet(0);
                session.untrackRequest(id);
                cancelMtprotoRequest(session.connMgr, id);
                // Per-channel timeout is transient — never mark channel dead
                session.onChannelSettled(index, null, false, false);
            };
        }

        void setActiveRequest(int reqId) {
            int prev = currentReqId.getAndSet(reqId);
            if (prev > 0 && prev != reqId) {
                session.untrackRequest(prev);
            }
            session.trackRequest(reqId);
        }

        void settle(List<ScrapedProxy> scraped, boolean succeeded, boolean markDead) {
            if (!done.compareAndSet(false, true)) return;
            session.mainHandler.removeCallbacks(timeoutRunnable);
            int id = currentReqId.getAndSet(0);
            session.untrackRequest(id);
            session.onChannelSettled(index, scraped, succeeded, markDead);
        }
    }

    private static final class AdapterMethods {
        Method getItemViewType;
        Method getItemId;
        Method isEnabled;
        Method onBindViewHolder;
        Method notifyDataSetChanged;
        Method notifyItemChanged;
    }

    public static boolean isEnabled() {
        return ProxyScraperConfig.isEnabled();
    }

    public static List<String> getConfiguredChannels() {
        return ProxyScraperConfig.getChannels();
    }

    public static void clearChannelCache() {
        CHANNEL_CACHE.clear();
        ProxyScraperConfig.clearCachedPeers();
    }

    private static ResolvedChannel lookupCachedChannel(long userId, String username) {
        String key = ProxyScraperConfig.buildPeerCacheKey(userId, username);
        if (key == null) return null;
        ResolvedChannel mem = CHANNEL_CACHE.get(key);
        if (mem != null) return mem;
        ProxyScraperConfig.CachedPeer persisted = ProxyScraperConfig.getCachedPeer(userId, username);
        if (persisted != null && persisted.channelId != 0L) {
            ResolvedChannel rc = new ResolvedChannel(
                    persisted.channelId, persisted.accessHash, persisted.canonicalUsername);
            CHANNEL_CACHE.put(key, rc);
            return rc;
        }
        return null;
    }

    private static void saveCachedChannel(long userId, String username, ResolvedChannel channel) {
        if (channel == null || channel.channelId == 0L) return;
        String key = ProxyScraperConfig.buildPeerCacheKey(userId, username);
        if (key != null) {
            CHANNEL_CACHE.put(key, channel);
        }
        ProxyScraperConfig.putCachedPeer(userId, username, channel.channelId, channel.accessHash, channel.canonicalUsername);
    }

    private static void evictCachedChannel(long userId, String username) {
        String key = ProxyScraperConfig.buildPeerCacheKey(userId, username);
        if (key != null) {
            CHANNEL_CACHE.remove(key);
        }
        ProxyScraperConfig.removeCachedPeer(userId, username);
    }

    public static void refreshActiveInstances() {
        List<ActivityState> snapshot;
        synchronized (ACTIVITY_STATES) {
            snapshot = new ArrayList<>(ACTIVITY_STATES.values());
        }
        for (ActivityState state : snapshot) {
            if (state == null || state.scrapeRow < 0) continue;
            Object lv = state.getListView();
            if (lv instanceof View && ((View) lv).isAttachedToWindow()) {
                refreshRowUi(state, state.scrapeRow);
            }
        }
    }

    public static void init() {
        if (initialized) return;
        synchronized (ProxyScraper.class) {
            if (initialized) return;
            try {
                Class<?> proxyListCls = ClassLoad.getClass(ClassNames.PROXY_LIST_ACTIVITY, Utils.classLoader, false);
                if (proxyListCls == null) {
                    Logger.w("ProxyScraper: ProxyListActivity class not found");
                    return;
                }

                Method updateRowsMethod = resolveUpdateRowsMethod(proxyListCls);
                if (updateRowsMethod == null) {
                    Logger.w("ProxyScraper: ProxyListActivity.updateRows not found");
                    return;
                }
                cachedUpdateRowsMethod = updateRowsMethod;
                cachedRowFields = resolveRowFields(proxyListCls);
                cachedUseProxyRowField = resolveNamedIntField(proxyListCls, "useProxyRow");
                cachedProxyAddRowField = resolveNamedIntField(proxyListCls, "proxyAddRow");

                if (cachedRowFields.isEmpty()) {
                    Logger.w("ProxyScraper: no row index fields resolved on ProxyListActivity");
                    return;
                }

                hookUpdateRows(updateRowsMethod);
                hookCreateView(proxyListCls);
                hookDidReceivedNotification(proxyListCls);
                initialized = true;
            } catch (Throwable t) {
                Logger.e(t);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Hooks on ProxyListActivity & its ListAdapter
    // -------------------------------------------------------------------------

    private static void hookUpdateRows(Method updateRowsMethod) {
        HMethod.hookMethod(updateRowsMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                Integer d = UPDATE_ROWS_DEPTH.get();
                UPDATE_ROWS_DEPTH.set((d != null ? d : 0) + 1);
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                Integer d = UPDATE_ROWS_DEPTH.get();
                int next = Math.max(0, (d != null ? d : 1) - 1);
                UPDATE_ROWS_DEPTH.set(next);
                if (next > 0) return;

                Object activity = param.thisObject;
                if (activity == null) return;
                ActivityState state = getOrCreateState(activity);
                if (!isEnabled()) {
                    state.scrapeRow = -1;
                    state.cleanDeadRow = -1;
                    return;
                }

                int useRow = readUseProxyRow(activity);
                if (useRow < 0) {
                    state.scrapeRow = -1;
                    state.cleanDeadRow = -1;
                    return;
                }

                // Shift every row/count field after useProxyRow down by +2 for scrapeRow & cleanDeadRow
                for (Field f : cachedRowFields) {
                    if (f.equals(cachedUseProxyRowField)) continue;
                    try {
                        int val = f.getInt(activity);
                        if (val > useRow) {
                            f.setInt(activity, val + INJECTED_ROW_COUNT);
                        }
                    } catch (Throwable ignored) {}
                }

                state.useProxyRow = useRow;
                state.scrapeRow = useRow + 1;
                state.cleanDeadRow = useRow + 2;
                state.lastDeadCount = countDeadProxies();

                boolean notify = param.args != null && param.args.length > 0
                        && Boolean.TRUE.equals(param.args[0]);
                if (notify) {
                    Object adapter = state.getListAdapter();
                    if (adapter == null) adapter = findListAdapter(activity);
                    if (adapter != null) {
                        state.setListAdapter(adapter);
                        invokeNotifyDataSetChanged(adapter);
                    }
                }
            }
        });
    }

    private static void hookCreateView(Class<?> proxyListCls) {
        Method createView = resolveCreateViewMethod(proxyListCls);
        if (createView == null) {
            Logger.w("ProxyScraper: ProxyListActivity.createView not found");
            return;
        }
        HMethod.hookMethod(createView, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                Object activity = param.thisObject;
                if (activity == null) return;
                try {
                    ActivityState state = getOrCreateState(activity);
                    Object listView = findListView(activity);
                    Object listAdapter = findListAdapter(activity);
                    state.setListView(listView);
                    state.setListAdapter(listAdapter);

                    if (listAdapter != null) {
                        ADAPTER_TO_ACTIVITY.put(listAdapter, new WeakReference<>(activity));
                        ensureAdapterClassHooked(listAdapter.getClass());
                    }
                    if (listView != null) {
                        wrapItemClickListener(listView, activity, state);
                        wrapItemLongClickListener(listView, activity, state);
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        });
    }

    private static void hookDidReceivedNotification(Class<?> proxyListCls) {
        Method didRecv = ReflectHelper.findMethodExactIfExists(
                proxyListCls, "didReceivedNotification", int.class, int.class, Object[].class);
        if (didRecv == null) return;
        HMethod.hookMethod(didRecv, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                Object activity = param.thisObject;
                if (activity == null || !isEnabled()) return;
                ActivityState state = ACTIVITY_STATES.get(activity);
                if (state == null || state.cleanDeadRow < 0) return;

                int dead = countDeadProxies();
                if (dead != state.lastDeadCount) {
                    state.lastDeadCount = dead;
                    refreshRowUi(state, state.cleanDeadRow);
                }
            }
        });
    }

    private static Object getActivityForAdapter(Object adapter) {
        WeakReference<Object> ref = ADAPTER_TO_ACTIVITY.get(adapter);
        return ref != null ? ref.get() : null;
    }

    private static void ensureAdapterClassHooked(Class<?> adapterCls) {
        if (adapterCls == null || !HOOKED_ADAPTER_CLASSES.add(adapterCls)) return;
        AdapterMethods am = resolveAdapterMethods(adapterCls);
        ADAPTER_METHOD_CACHE.put(adapterCls, am);

        if (am.getItemViewType != null) {
            HMethod.hookMethod(am.getItemViewType, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    Object activity = getActivityForAdapter(param.thisObject);
                    if (activity == null || !isEnabled()) return;
                    ActivityState state = ACTIVITY_STATES.get(activity);
                    if (state == null || state.scrapeRow < 0) return;
                    int pos = (Integer) param.args[0];
                    if (pos == state.scrapeRow || pos == state.cleanDeadRow) {
                        int addRow = readProxyAddRow(activity);
                        if (addRow >= 0 && addRow != pos) {
                            // Reuse ProxyListActivity's native TextSettingsCell viewType
                            param.args[0] = addRow;
                        }
                    }
                }
            });
        }

        if (am.getItemId != null) {
            HMethod.hookMethod(am.getItemId, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    Object activity = getActivityForAdapter(param.thisObject);
                    if (activity == null || !isEnabled()) return;
                    ActivityState state = ACTIVITY_STATES.get(activity);
                    if (state == null || state.scrapeRow < 0) return;
                    int pos = (Integer) param.args[0];
                    if (pos == state.scrapeRow) {
                        param.setResult(SCRAPE_STABLE_ID);
                    } else if (pos == state.cleanDeadRow) {
                        param.setResult(CLEAN_DEAD_STABLE_ID);
                    }
                }
            });
        }

        if (am.isEnabled != null) {
            HMethod.hookMethod(am.isEnabled, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    Object activity = getActivityForAdapter(param.thisObject);
                    if (activity == null || !isEnabled()) return;
                    View itemView = extractViewHolderItemView(param.args[0]);
                    if (itemView != null && itemView.getTag(TAG_INJECTED_ROW) != null) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            });
        }

        if (am.onBindViewHolder != null) {
            HMethod.hookMethod(am.onBindViewHolder, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    Object activity = getActivityForAdapter(param.thisObject);
                    if (activity == null) return;
                    ActivityState state = ACTIVITY_STATES.get(activity);
                    View itemView = extractViewHolderItemView(param.args[0]);
                    if (state == null || !isEnabled() || state.scrapeRow < 0) {
                        if (itemView != null) itemView.setTag(TAG_INJECTED_ROW, null);
                        return;
                    }
                    int pos = (Integer) param.args[1];
                    if (pos == state.scrapeRow) {
                        if (itemView != null) {
                            itemView.setTag(TAG_INJECTED_ROW, ROW_KIND_SCRAPE);
                            bindScrapeRowView(itemView, state);
                        }
                        param.setResult(null);
                    } else if (pos == state.cleanDeadRow) {
                        if (itemView != null) {
                            itemView.setTag(TAG_INJECTED_ROW, ROW_KIND_CLEAN_DEAD);
                            bindCleanDeadRowView(itemView, param.thisObject, state);
                        }
                        param.setResult(null);
                    } else if (itemView != null) {
                        itemView.setTag(TAG_INJECTED_ROW, null);
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    Object activity = getActivityForAdapter(param.thisObject);
                    if (activity == null || !isEnabled()) return;
                    ActivityState state = ACTIVITY_STATES.get(activity);
                    if (state == null || state.scrapeRow < 0) return;
                    int pos = (Integer) param.args[1];
                    if (pos != state.useProxyRow) return;

                    View itemView = extractViewHolderItemView(param.args[0]);
                    if (itemView == null) return;

                    // Capture exact active Telegram primary text color from Use Proxy's TextView
                    TextView tv = findFirstTextView(itemView);
                    if (tv != null) {
                        state.primaryTextColor = tv.getCurrentTextColor();
                    }
                    // Ensure Use Proxy draws its bottom divider above Scrape Proxies
                    if (itemView.willNotDraw()) {
                        ensureUseProxyDivider(itemView, tv);
                    }
                }
            });
        }
    }

    private static void bindScrapeRowView(View cell, ActivityState state) {
        String title = Translator.get(Keys.ProxyScraperRowTitle);
        String value = state.scraping
                ? (state.scrapingLabel != null
                        ? state.scrapingLabel
                        : Translator.get(Keys.ProxyScraperFetching))
                : ProxyScraperConfig.formatChannelsBadge(ProxyScraperConfig.getChannels());
        // Always draw divider above cleanDeadRow
        bindTextSettingsCell(cell, state, title, value, true);
    }

    private static void bindCleanDeadRowView(View cell, Object adapter, ActivityState state) {
        int deadCount = countDeadProxies();
        state.lastDeadCount = deadCount;
        String title = Translator.get(Keys.ProxyScraperRemoveDeadTitle);
        String value = deadCount > 0 ? String.valueOf(deadCount) : "";
        boolean showDivider = adapter != null && shouldShowDividerAfter(adapter, state, state.cleanDeadRow);
        bindTextSettingsCell(cell, state, title, value, showDivider);
    }

    private static boolean shouldShowDividerAfter(Object adapter, ActivityState state, int rowPos) {
        try {
            AdapterMethods am = ADAPTER_METHOD_CACHE.get(adapter.getClass());
            if (am == null || am.getItemViewType == null) return false;
            int nextRow = rowPos + 1;
            Object useType = am.getItemViewType.invoke(adapter, state.useProxyRow);
            Object nextType = am.getItemViewType.invoke(adapter, nextRow);
            // If row below is another switch row (Auto-Switch Proxy), show divider inside same card
            return useType != null && useType.equals(nextType);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void bindTextSettingsCell(
            View cell, ActivityState state, String title, String value, boolean divider) {
        try {
            // Restore normal primary text color in case this ViewHolder was recycled from Add/Delete Proxy
            int primaryColor = state.primaryTextColor != null
                    ? state.primaryTextColor
                    : (Theme.isLight() ? 0xFF222222 : 0xFFFFFFFF);
            try {
                Method setTextColor = ReflectHelper.findMethodExactIfExists(cell.getClass(), "setTextColor", int.class);
                if (setTextColor != null) {
                    setTextColor.invoke(cell, primaryColor);
                } else {
                    TextView tv = findFirstTextView(cell);
                    if (tv != null) tv.setTextColor(primaryColor);
                }
            } catch (Throwable ignored) {}

            // Prefer 4-arg setTextAndValue(CharSequence, CharSequence, boolean animated, boolean divider)
            Method set4 = findMethodByParamTypes(cell.getClass(),
                    CharSequence.class, CharSequence.class, boolean.class, boolean.class);
            if (set4 != null) {
                set4.invoke(cell, title, value, false, divider);
                return;
            }
            // Fallback 3-arg setTextAndValue(CharSequence/String, CharSequence/String, boolean divider)
            Method set3CharSeq = findMethodByParamTypes(cell.getClass(),
                    CharSequence.class, CharSequence.class, boolean.class);
            if (set3CharSeq != null) {
                set3CharSeq.invoke(cell, title, value, divider);
                return;
            }
            Method set3Str = findMethodByParamTypes(cell.getClass(),
                    String.class, String.class, boolean.class);
            if (set3Str != null) {
                set3Str.invoke(cell, title, value, divider);
                return;
            }
            // Last resort: setText(CharSequence, boolean)
            Method set2 = findMethodByParamTypes(cell.getClass(), CharSequence.class, boolean.class);
            if (set2 != null) {
                String combined = (value != null && !value.isEmpty()) ? (title + " (" + value + ")") : title;
                set2.invoke(cell, combined, divider);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void ensureUseProxyDivider(View checkCell, TextView titleTv) {
        try {
            CharSequence title = titleTv != null ? titleTv.getText() : null;
            if (title == null) return;

            Boolean checked = readCheckCellState(checkCell);
            if (checked == null) return;

            Method setTextAndCheck = findMethodByParamTypes(
                    checkCell.getClass(), CharSequence.class, boolean.class, boolean.class);
            if (setTextAndCheck != null) {
                setTextAndCheck.invoke(checkCell, title, checked.booleanValue(), true);
            }
        } catch (Throwable ignored) {}
    }

    private static Boolean readCheckCellState(View checkCell) {
        try {
            Method getCheckBox = ReflectHelper.findMethodExactIfExists(checkCell.getClass(), "getCheckBox");
            if (getCheckBox != null) {
                Object sw = getCheckBox.invoke(checkCell);
                if (sw != null) {
                    Method isChecked = ReflectHelper.findMethodExactIfExists(sw.getClass(), "isChecked");
                    if (isChecked != null) {
                        Object res = isChecked.invoke(sw);
                        if (res instanceof Boolean) return (Boolean) res;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void wrapItemClickListener(Object listView, Object activity, ActivityState state) {
        try {
            Object origListener = null;
            Class<?> listenerIface = null;
            Method setter = null;
            Field listenerField = null;

            Method getter = ReflectHelper.findMethodExactIfExists(listView.getClass(), "getOnItemClickListener");
            if (getter != null) {
                origListener = getter.invoke(listView);
                Class<?> ret = getter.getReturnType();
                if (origListener != null && ret.isInterface()) {
                    listenerIface = ret;
                    setter = ReflectHelper.findMethodExactIfExists(
                            listView.getClass(), "setOnItemClickListener", listenerIface);
                }
            }

            // R8 fallback (e.g. Nekogram 13.4.1 where setOnItemClickListener is inlined to a direct field write
            // and the interface method signature may be (View, int)->void or (int, View)->void)
            if (origListener == null || listenerIface == null) {
                listenerField = findListenerField(listView, void.class, true);
                if (listenerField == null) return;
                origListener = listenerField.get(listView);
                listenerIface = listenerField.getType();
                if (origListener == null || !listenerIface.isInterface()) return;
                setter = findSingleArgVoidSetter(listView.getClass(), listenerIface);
            }

            final Object finalOrig = origListener;
            Object proxy = Proxy.newProxyInstance(
                    listenerIface.getClassLoader(),
                    new Class<?>[]{listenerIface},
                    (p, method, args) -> {
                        if (args != null && isEnabled() && state.scrapeRow >= 0) {
                            Integer clickedPos = extractFirstIntArg(args);
                            if (clickedPos != null) {
                                if (clickedPos == state.scrapeRow) {
                                    onScrapeClicked(activity, state);
                                    return null;
                                }
                                if (clickedPos == state.cleanDeadRow) {
                                    onCleanDeadClicked(activity, state);
                                    return null;
                                }
                            }
                        }
                        return method.invoke(finalOrig, args);
                    });
            if (setter != null) {
                setter.invoke(listView, proxy);
            } else if (listenerField != null) {
                listenerField.set(listView, proxy);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void wrapItemLongClickListener(Object listView, Object activity, ActivityState state) {
        try {
            Class<?> lvCls = listView.getClass();
            Method selectedSetter = null;
            Class<?> selectedIface = null;
            Object selectedOrig = null;
            Field selectedField = null;

            Method fallbackSimpleSetter = null;
            Class<?> fallbackSimpleIface = null;

            for (Method m : lvCls.getMethods()) {
                if (!"setOnItemLongClickListener".equals(m.getName()) || m.getParameterTypes().length != 1) {
                    continue;
                }
                Class<?> iface = m.getParameterTypes()[0];
                if (!iface.isInterface()) continue;

                Object existing = findInstanceFieldByType(listView, iface);
                if (existing != null) {
                    selectedSetter = m;
                    selectedIface = iface;
                    selectedOrig = existing;
                    break;
                }

                Method[] ifaceMethods = iface.getDeclaredMethods();
                if (ifaceMethods.length == 1 && ifaceMethods[0].getReturnType() == boolean.class) {
                    fallbackSimpleSetter = m;
                    fallbackSimpleIface = iface;
                }
            }

            if (selectedSetter == null) {
                selectedSetter = fallbackSimpleSetter;
                selectedIface = fallbackSimpleIface;
            }

            // R8 fallback (e.g. Nekogram 13.4.1 where setOnItemLongClickListener is renamed and
            // its interface method is (int, View)->boolean or (View, int)->boolean)
            if (selectedSetter == null || selectedIface == null) {
                selectedField = findListenerField(listView, boolean.class, true);
                if (selectedField == null) {
                    selectedField = findListenerField(listView, boolean.class, false);
                }
                if (selectedField == null) return;
                selectedIface = selectedField.getType();
                selectedOrig = selectedField.get(listView);
                selectedSetter = findSingleArgVoidSetter(lvCls, selectedIface);
            }
            if (selectedIface == null || (selectedSetter == null && selectedField == null)) return;

            final Object finalOrig = selectedOrig;
            Object proxy = Proxy.newProxyInstance(
                    selectedIface.getClassLoader(),
                    new Class<?>[]{selectedIface},
                    (p, method, args) -> {
                        if (method.getReturnType() == boolean.class
                                && args != null
                                && isEnabled()
                                && state.scrapeRow >= 0) {
                            Integer clickedPos = extractFirstIntArg(args);
                            if (clickedPos != null) {
                                if (clickedPos == state.scrapeRow) {
                                    openConfigSheetFromProxyList(activity, state);
                                    return Boolean.TRUE;
                                }
                                if (clickedPos == state.cleanDeadRow) {
                                    return Boolean.TRUE;
                                }
                            }
                        }
                        if (finalOrig != null) {
                            return method.invoke(finalOrig, args);
                        }
                        return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
                    });
            if (selectedSetter != null) {
                selectedSetter.invoke(listView, proxy);
            } else {
                selectedField.set(listView, proxy);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static Field findListenerField(Object listView, Class<?> expectedRet, boolean requireNonNull) {
        for (Class<?> cur = listView.getClass(); cur != null && cur != ViewGroup.class && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> type = f.getType();
                if (!type.isInterface() || !isViewIntListenerInterface(type, expectedRet)) continue;
                try {
                    f.setAccessible(true);
                    if (!requireNonNull || f.get(listView) != null) {
                        return f;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    static boolean isViewIntListenerInterface(Class<?> iface, Class<?> expectedRet) {
        Method[] methods = iface.getDeclaredMethods();
        if (methods.length != 1) return false;
        Method m = methods[0];
        if (m.getReturnType() != expectedRet) return false;
        Class<?>[] p = m.getParameterTypes();
        if (p.length != 2) return false;
        return (p[0] == View.class && p[1] == int.class)
                || (p[0] == int.class && p[1] == View.class);
    }

    private static Method findSingleArgVoidSetter(Class<?> cls, Class<?> paramType) {
        for (Class<?> cur = cls; cur != null && cur != ViewGroup.class && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 1 && p[0] == paramType) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Object findInstanceFieldByType(Object target, Class<?> fieldType) {
        for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType() == fieldType) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(target);
                        if (v != null) return v;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static void openConfigSheetFromProxyList(Object activity, ActivityState state) {
        Context ctx = resolveToastContext(state);
        if (ctx == null) return;
        ProxyScraperSheet.show(ctx, () -> {
            boolean enabled = ProxyScraperConfig.isEnabled();
            if (ConfigManager.proxyScraper != null) {
                ConfigManager.proxyScraper.setEnable(enabled);
            }
            if (enabled != (state.scrapeRow >= 0)) {
                refreshProxyListActivity(activity, state);
            } else if (state.scrapeRow >= 0) {
                refreshRowUi(state, state.scrapeRow);
            }
        });
    }

    private static Integer extractFirstIntArg(Object[] args) {
        for (Object a : args) {
            if (a instanceof Integer) return (Integer) a;
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Feature #1: Remove dead (checked-unavailable) proxies
    // -------------------------------------------------------------------------

    private static void onCleanDeadClicked(Object activity, ActivityState state) {
        Context ctx = resolveToastContext(state);
        try {
            Class<?> sharedConfigCls = ClassLoad.getClass(ClassNames.SHARED_CONFIG, Utils.classLoader, false);
            Class<?> proxyInfoCls = ClassLoad.getClass(ClassNames.PROXY_INFO, Utils.classLoader, false);
            if (sharedConfigCls == null || proxyInfoCls == null) return;

            List<Object> deadProxies = collectDeadProxies(sharedConfigCls, proxyInfoCls);
            if (deadProxies.isEmpty()) {
                state.lastDeadCount = 0;
                refreshRowUi(state, state.cleanDeadRow);
                showToast(ctx, Translator.get(Keys.ProxyScraperNoDead));
                return;
            }

            Method deleteMethod = resolveDeleteProxyMethod(sharedConfigCls, proxyInfoCls);
            if (deleteMethod == null) {
                Logger.w("ProxyScraper: SharedConfig.deleteProxy not found");
                return;
            }
            deleteMethod.setAccessible(true);

            int removed = 0;
            for (Object dead : deadProxies) {
                try {
                    deleteMethod.invoke(null, dead);
                    removed++;
                } catch (Throwable err) {
                    Logger.w("ProxyScraper: deleteProxy failed -> " + err);
                }
            }

            state.lastDeadCount = countDeadProxies();
            refreshProxyListActivity(activity, state);
            if (removed > 0) {
                String msg = String.format(
                        Locale.getDefault(), Translator.get(Keys.ProxyScraperDeadRemoved), removed);
                showToast(ctx, msg);
            } else {
                showToast(ctx, Translator.get(Keys.ProxyScraperNoDead));
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static int countDeadProxies() {
        try {
            Class<?> sharedConfigCls = ClassLoad.getClass(ClassNames.SHARED_CONFIG, Utils.classLoader, false);
            Class<?> proxyInfoCls = ClassLoad.getClass(ClassNames.PROXY_INFO, Utils.classLoader, false);
            if (sharedConfigCls == null || proxyInfoCls == null) return 0;
            return collectDeadProxies(sharedConfigCls, proxyInfoCls).size();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static List<Object> collectDeadProxies(Class<?> sharedConfigCls, Class<?> proxyInfoCls) {
        List<Object> dead = new ArrayList<>();
        try {
            Field listField = findMappedField(sharedConfigCls, "SharedConfig", "proxyList");
            if (listField == null) return dead;
            Object rawList = listField.get(null);
            if (!(rawList instanceof List)) return dead;

            Field curField = findMappedField(sharedConfigCls, "SharedConfig", "currentProxy");
            Object currentProxy = curField != null ? curField.get(null) : null;

            Field checkingF = findMappedField(proxyInfoCls, "ProxyInfo", "checking");
            Field availableF = findMappedField(proxyInfoCls, "ProxyInfo", "available");
            Field checkTimeF = findMappedField(proxyInfoCls, "ProxyInfo", "availableCheckTime");
            if (checkingF == null || availableF == null || checkTimeF == null) return dead;

            List<?> snapshot = new ArrayList<>((List<?>) rawList);
            for (Object item : snapshot) {
                if (item == null || item == currentProxy) continue;
                boolean checking = checkingF.getBoolean(item);
                boolean available = availableF.getBoolean(item);
                long checkTime = checkTimeF.getLong(item);
                if (isProxyDead(false, checking, available, checkTime)) {
                    dead.add(item);
                }
            }
        } catch (Throwable ignored) {}
        return dead;
    }

    static boolean isProxyDead(boolean isCurrent, boolean checking, boolean available, long availableCheckTime) {
        return !isCurrent && !checking && !available && availableCheckTime > 0L;
    }

    // -------------------------------------------------------------------------
    // Public MTProto channel verifier (used by ProxyScraperSheet)
    // -------------------------------------------------------------------------

    public static VerifyHandle verifyChannel(String rawUsername, ChannelVerifyCallback callback) {
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final String cleaned = ProxyScraperConfig.normalizeChannelToken(rawUsername);
        if (cleaned == null) {
            mainHandler.post(() -> {
                if (callback != null) {
                    callback.onResult(new ChannelVerifyResult(rawUsername != null ? rawUsername : "", VerifyStatus.NOT_FOUND, 0));
                }
            });
            return () -> {};
        }

        final int account = resolveAccountIndex(null);
        final long userId = resolveUserId(account);
        final Object connMgr = getConnectionsManagerInstance(account);
        if (connMgr == null) {
            mainHandler.post(() -> {
                if (callback != null) {
                    callback.onResult(new ChannelVerifyResult(cleaned, VerifyStatus.NETWORK_ERROR, 0));
                }
            });
            return () -> {};
        }

        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicInteger activeReqId = new AtomicInteger(0);
        final Runnable timeoutTask = () -> {
            if (!done.compareAndSet(false, true)) return;
            cancelMtprotoRequest(connMgr, activeReqId.get());
            if (callback != null) {
                callback.onResult(new ChannelVerifyResult(cleaned, VerifyStatus.NETWORK_ERROR, 0));
            }
        };

        final VerifyHandle handle = () -> {
            if (done.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeoutTask);
                cancelMtprotoRequest(connMgr, activeReqId.get());
            }
        };

        final ChannelVerifyCallback complete = result -> mainHandler.post(() -> {
            if (!done.compareAndSet(false, true)) return;
            mainHandler.removeCallbacks(timeoutTask);
            if (callback != null) {
                callback.onResult(result);
            }
        });

        mainHandler.postDelayed(timeoutTask, REQUEST_TIMEOUT_MS);

        ResolvedChannel cached = lookupCachedChannel(userId, cleaned);
        if (cached != null) {
            verifyChannelHistory(userId, connMgr, cleaned, cached, true, done, activeReqId, complete);
        } else {
            verifyChannelResolve(userId, connMgr, cleaned, done, activeReqId, complete);
        }
        return handle;
    }

    private static void verifyChannelResolve(
            long userId,
            Object connMgr,
            String cleaned,
            AtomicBoolean done,
            AtomicInteger activeReqId,
            ChannelVerifyCallback complete) {
        try {
            Object resolveReq = buildResolveUsernameRequest(cleaned);
            if (resolveReq == null) {
                complete.onResult(new ChannelVerifyResult(cleaned, VerifyStatus.NETWORK_ERROR, 0));
                return;
            }
            Object resolveDelegate = RequestDelegate.run((response, error) -> {
                if (done.get()) return;
                if (error != null || response == null) {
                    String errText = extractTlErrorText(error);
                    VerifyStatus status = isPermanentChannelError(errText)
                            ? VerifyStatus.NOT_FOUND
                            : VerifyStatus.NETWORK_ERROR;
                    Logger.w("ProxyScraper.verifyChannel(@" + cleaned + ") resolve failed: " + formatTlError(error));
                    complete.onResult(new ChannelVerifyResult(cleaned, status, 0));
                    return;
                }
                ResolvedChannel channel = extractChannelFromResolvedPeer(response);
                if (channel == null) {
                    complete.onResult(new ChannelVerifyResult(cleaned, VerifyStatus.NOT_FOUND, 0));
                    return;
                }
                String resolvedName = (channel.canonicalUsername != null && !channel.canonicalUsername.isEmpty())
                        ? channel.canonicalUsername
                        : cleaned;
                saveCachedChannel(userId, resolvedName, channel);
                if (!resolvedName.equalsIgnoreCase(cleaned)) {
                    saveCachedChannel(userId, cleaned, channel);
                }
                verifyChannelHistory(userId, connMgr, resolvedName, channel, false, done, activeReqId, complete);
            });
            int reqId = sendMtprotoRequest(connMgr, resolveReq, resolveDelegate);
            if (reqId < 0) {
                complete.onResult(new ChannelVerifyResult(cleaned, VerifyStatus.NETWORK_ERROR, 0));
            } else {
                activeReqId.set(reqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            complete.onResult(new ChannelVerifyResult(cleaned, VerifyStatus.NETWORK_ERROR, 0));
        }
    }

    private static void verifyChannelHistory(
            long userId,
            Object connMgr,
            String username,
            ResolvedChannel channel,
            boolean allowCacheRetry,
            AtomicBoolean done,
            AtomicInteger activeReqId,
            ChannelVerifyCallback complete) {
        try {
            String resolvedName = (channel.canonicalUsername != null && !channel.canonicalUsername.isEmpty())
                    ? channel.canonicalUsername
                    : username;
            Object histReq = buildGetHistoryRequest(channel.channelId, channel.accessHash, HISTORY_LIMIT);
            if (histReq == null) {
                complete.onResult(new ChannelVerifyResult(resolvedName, VerifyStatus.NETWORK_ERROR, 0));
                return;
            }
            Object histDelegate = RequestDelegate.run((hResp, hErr) -> {
                if (done.get()) return;
                if (hErr != null || hResp == null) {
                    if (allowCacheRetry) {
                        evictCachedChannel(userId, username);
                        verifyChannelResolve(userId, connMgr, username, done, activeReqId, complete);
                        return;
                    }
                    String errText = extractTlErrorText(hErr);
                    VerifyStatus status = isPermanentChannelError(errText)
                            ? VerifyStatus.NOT_FOUND
                            : VerifyStatus.NETWORK_ERROR;
                    Logger.w("ProxyScraper.verifyChannel(@" + resolvedName + ") history failed: " + formatTlError(hErr));
                    complete.onResult(new ChannelVerifyResult(resolvedName, status, 0));
                    return;
                }
                List<?> messages = extractMessagesList(hResp);
                List<ScrapedProxy> scraped = extractProxiesFromMessages(messages, MAX_IMPORT_PER_SCRAPE);
                if (scraped.isEmpty()) {
                    complete.onResult(new ChannelVerifyResult(resolvedName, VerifyStatus.NO_PROXIES, 0));
                } else {
                    complete.onResult(new ChannelVerifyResult(resolvedName, VerifyStatus.OK, scraped.size()));
                }
            });
            int histReqId = sendMtprotoRequest(connMgr, histReq, histDelegate);
            if (histReqId < 0) {
                complete.onResult(new ChannelVerifyResult(resolvedName, VerifyStatus.NETWORK_ERROR, 0));
            } else {
                activeReqId.set(histReqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            complete.onResult(new ChannelVerifyResult(username, VerifyStatus.NETWORK_ERROR, 0));
        }
    }

    // -------------------------------------------------------------------------
    // Native MTProto multi-channel scrape (parallel waves + per-channel timeout)
    // -------------------------------------------------------------------------

    private static void onScrapeClicked(Object activity, ActivityState state) {
        if (state.scraping) return;
        int account = resolveAccountIndex(activity);
        Object connMgr = getConnectionsManagerInstance(account);
        if (connMgr == null) {
            showToast(resolveToastContext(state), Translator.get(Keys.ProxyScraperFailed));
            return;
        }

        List<String> channels = getConfiguredChannels();
        long userId = resolveUserId(account);
        Set<String> existingKeys = collectExistingProxyKeys();
        int maxCount = ProxyScraperConfig.getMaxCount();
        int fetchMode = ProxyScraperConfig.getFetchMode();

        state.scraping = true;
        ScrapeSession session = new ScrapeSession(
                account, userId, connMgr, activity, state, channels, existingKeys, maxCount, fetchMode);

        int waves = (channels.size() + session.maxConcurrency - 1) / session.maxConcurrency;
        long totalTimeoutMs = Math.min(MAX_SESSION_TIMEOUT_MS, Math.max(REQUEST_TIMEOUT_MS, waves * PER_CHANNEL_TIMEOUT_MS + 4_000L));
        session.mainHandler.postDelayed(session.timeoutTask, totalTimeoutMs);

        session.dispatchMore();
    }

    private static void startChannelScrapeTask(ScrapeSession session, int index) {
        if (session.completed.get()) return;
        String username = session.channels.get(index);
        ChannelTask task = new ChannelTask(session, index, username);
        session.mainHandler.postDelayed(task.timeoutRunnable, PER_CHANNEL_TIMEOUT_MS);

        ResolvedChannel cached = lookupCachedChannel(session.userId, username);
        if (cached != null) {
            fetchChannelHistory(task, cached, true);
        } else {
            resolveChannelAndFetch(task);
        }
    }

    private static void resolveChannelAndFetch(ChannelTask task) {
        try {
            Object req = buildResolveUsernameRequest(task.username);
            if (req == null) {
                Logger.w("ProxyScraper: failed building TL_contacts_resolveUsername");
                task.settle(null, false, false);
                return;
            }
            Object delegate = RequestDelegate.run((response, error) -> {
                if (task.done.get() || task.session.completed.get()) return;
                if (error != null || response == null) {
                    Logger.w("ProxyScraper: resolveUsername(@" + task.username + ") failed: " + formatTlError(error));
                    boolean dead = isPermanentChannelError(extractTlErrorText(error));
                    task.settle(null, false, dead);
                    return;
                }
                ResolvedChannel channel = extractChannelFromResolvedPeer(response);
                if (channel == null) {
                    Logger.w("ProxyScraper: could not extract channel @" + task.username);
                    task.settle(null, false, true);
                    return;
                }
                saveCachedChannel(task.session.userId, task.username, channel);
                fetchChannelHistory(task, channel, false);
            });
            int reqId = sendMtprotoRequest(task.session.connMgr, req, delegate);
            if (reqId < 0) {
                task.settle(null, false, false);
            } else {
                task.setActiveRequest(reqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            task.settle(null, false, false);
        }
    }

    private static void fetchChannelHistory(ChannelTask task, ResolvedChannel channel, boolean allowCacheRetry) {
        try {
            Object req = buildGetHistoryRequest(channel.channelId, channel.accessHash, task.session.perChannelLimit);
            if (req == null) {
                Logger.w("ProxyScraper: failed building TL_messages_getHistory");
                task.settle(null, false, false);
                return;
            }
            Object delegate = RequestDelegate.run((response, error) -> {
                if (task.done.get() || task.session.completed.get()) return;
                if (error != null || response == null) {
                    if (allowCacheRetry) {
                        evictCachedChannel(task.session.userId, task.username);
                        resolveChannelAndFetch(task);
                        return;
                    }
                    Logger.w("ProxyScraper: getHistory(@" + task.username + ") failed: " + formatTlError(error));
                    boolean dead = isPermanentChannelError(extractTlErrorText(error));
                    task.settle(null, false, dead);
                    return;
                }

                List<?> messages = extractMessagesList(response);
                // Extract plenty per channel so already-saved proxies don't starve fresh ones
                int extractCap = Math.max(task.session.maxCount * 2, 60);
                List<ScrapedProxy> scraped = extractProxiesFromMessages(messages, extractCap);
                task.settle(scraped, true, scraped.isEmpty());
            });
            int reqId = sendMtprotoRequest(task.session.connMgr, req, delegate);
            if (reqId < 0) {
                task.settle(null, false, false);
            } else {
                task.setActiveRequest(reqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            task.settle(null, false, false);
        }
    }

    private static Object buildResolveUsernameRequest(String username) {
        try {
            Class<?> cls = ClassLoad.getClass(ClassNames.TL_CONTACTS_RESOLVE_USERNAME, Utils.classLoader, false);
            if (cls == null) return null;
            Object req = ClassLoad.instantiateTlClass(
                    cls, Obfuscate.getTlDiscriminator(ClassNames.TL_CONTACTS_RESOLVE_USERNAME));
            if (req == null) return null;
            Field f = findMappedField(cls, "TL_contacts_resolveUsername", "username");
            if (f == null) return null;
            f.set(req, username);
            return req;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static ResolvedChannel extractChannelFromResolvedPeer(Object resolvedPeer) {
        try {
            Class<?> cls = resolvedPeer.getClass();
            Field chatsField = findMappedField(cls, "TL_contacts_resolvedPeer", "chats");
            List<?> chats = null;
            if (chatsField != null) {
                Object v = chatsField.get(resolvedPeer);
                if (v instanceof List) chats = (List<?>) v;
            }
            if (chats == null || chats.isEmpty()) {
                // Fallback: find any non-empty List containing a TLRPC$Chat instance
                Class<?> chatCls = ClassLoad.getClass(ClassNames.TLRPC_CHAT, Utils.classLoader, false);
                for (Field f : cls.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || !List.class.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    Object v = f.get(resolvedPeer);
                    if (v instanceof List && !((List<?>) v).isEmpty()) {
                        Object first = ((List<?>) v).get(0);
                        if (chatCls == null || chatCls.isInstance(first)) {
                            chats = (List<?>) v;
                            break;
                        }
                    }
                }
            }
            if (chats == null || chats.isEmpty()) return null;

            Object chat = chats.get(0);
            if (chat == null) return null;

            long id = readLongField(chat, "TLRPC$Chat", "id");
            long accessHash = readLongField(chat, "TLRPC$Chat", "access_hash");
            if (id == 0L) return null;
            String canonicalUsername = readStringField(chat, "TLRPC$Chat", "username");
            if (canonicalUsername != null) {
                canonicalUsername = ProxyScraperConfig.normalizeChannelToken(canonicalUsername);
            }
            return new ResolvedChannel(id, accessHash, canonicalUsername);
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static Object buildGetHistoryRequest(long channelId, long accessHash, int limit) {
        try {
            Class<?> inputPeerCls = ClassLoad.getClass(ClassNames.TL_INPUT_PEER_CHANNEL, Utils.classLoader, false);
            Class<?> reqCls = ClassLoad.getClass(ClassNames.TL_MESSAGES_GET_HISTORY, Utils.classLoader, false);
            if (inputPeerCls == null || reqCls == null) return null;

            Object inputPeer = ClassLoad.instantiateTlClass(
                    inputPeerCls, Obfuscate.getTlDiscriminator(ClassNames.TL_INPUT_PEER_CHANNEL));
            if (inputPeer == null) return null;
            if (!writeLongField(inputPeer, "TLRPC$InputPeer", "channel_id", channelId)) return null;
            writeLongField(inputPeer, "TLRPC$InputPeer", "access_hash", accessHash);

            Object req = ClassLoad.instantiateTlClass(
                    reqCls, Obfuscate.getTlDiscriminator(ClassNames.TL_MESSAGES_GET_HISTORY));
            if (req == null) return null;
            Field peerField = findMappedField(reqCls, "TL_messages_getHistory", "peer");
            if (peerField == null) {
                for (Field f : reqCls.getDeclaredFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && f.getType().isAssignableFrom(inputPeerCls)) {
                        f.setAccessible(true);
                        peerField = f;
                        break;
                    }
                }
            }
            if (peerField == null) return null;
            peerField.set(req, inputPeer);

            Field limitField = findMappedField(reqCls, "TL_messages_getHistory", "limit");
            if (limitField != null) {
                limitField.setInt(req, limit);
            }
            return req;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static List<?> extractMessagesList(Object response) {
        if (response == null) return Collections.emptyList();
        try {
            Class<?> cls = response.getClass();
            Field f = findMappedField(cls, "TLRPC$messages_Messages", "messages");
            if (f != null) {
                Object v = f.get(response);
                if (v instanceof List) return (List<?>) v;
            }
            Class<?> msgCls = ClassLoad.getClass(ClassNames.MESSAGE, Utils.classLoader, false);
            for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field cand : c.getDeclaredFields()) {
                    if (Modifier.isStatic(cand.getModifiers()) || !List.class.isAssignableFrom(cand.getType())) {
                        continue;
                    }
                    cand.setAccessible(true);
                    Object v = cand.get(response);
                    if (v instanceof List && !((List<?>) v).isEmpty()) {
                        Object first = ((List<?>) v).get(0);
                        if (msgCls == null || msgCls.isInstance(first)) {
                            return (List<?>) v;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        return Collections.emptyList();
    }

    private static Object getConnectionsManagerInstance(int account) {
        try {
            Class<?> cmCls = ClassLoad.getClass(ClassNames.CONNECTIONS_MANAGER, Utils.classLoader, false);
            if (cmCls == null) return null;
            String getInst = Obfuscate.getMethodName("ConnectionsManager", "getInstance");
            Method m = ReflectHelper.findMethodExactIfExists(cmCls, getInst, int.class);
            if (m == null && !"getInstance".equals(getInst)) {
                m = ReflectHelper.findMethodExactIfExists(cmCls, "getInstance", int.class);
            }
            if (m == null) return null;
            m.setAccessible(true);
            return m.invoke(null, account);
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static int sendMtprotoRequest(Object connMgr, Object req, Object delegate) {
        if (connMgr == null || req == null || delegate == null) return -1;
        try {
            Class<?> tlObjCls = ClassLoad.getClass(ClassNames.TL_OBJECT, Utils.classLoader, false);
            Class<?> delCls = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE, Utils.classLoader, false);
            String sendName = Obfuscate.getMethodName("ConnectionsManager", "sendRequest");
            Method m = null;
            if (tlObjCls != null && delCls != null) {
                m = ReflectHelper.findMethodExactIfExists(connMgr.getClass(), sendName, tlObjCls, delCls);
                if (m == null && !"sendRequest".equals(sendName)) {
                    m = ReflectHelper.findMethodExactIfExists(connMgr.getClass(), "sendRequest", tlObjCls, delCls);
                }
            }
            if (m == null) {
                Object res = ReflectHelper.callMethod(connMgr, sendName, req, delegate);
                return res instanceof Integer ? (Integer) res : 0;
            }
            m.setAccessible(true);
            Object res = m.invoke(connMgr, req, delegate);
            return res instanceof Integer ? (Integer) res : 0;
        } catch (Throwable t) {
            Logger.e(t);
            return -1;
        }
    }

    private static void cancelMtprotoRequest(Object connMgr, int reqId) {
        if (connMgr == null || reqId <= 0) return;
        try {
            Method cancel = ReflectHelper.findMethodExactIfExists(
                    connMgr.getClass(), "cancelRequest", int.class, boolean.class);
            if (cancel != null) {
                cancel.setAccessible(true);
                cancel.invoke(connMgr, reqId, true);
            }
        } catch (Throwable ignored) {}
    }

    private static String extractTlErrorText(Object error) {
        if (error == null) return "";
        try {
            Field textF = ReflectHelper.findFieldIfExists(error.getClass(), "text");
            if (textF != null) {
                textF.setAccessible(true);
                Object v = textF.get(error);
                if (v != null) return v.toString();
            }
        } catch (Throwable ignored) {}
        return error.toString();
    }

    static boolean isPermanentChannelError(String errorText) {
        if (errorText == null || errorText.isEmpty()) return false;
        String upper = errorText.toUpperCase(Locale.US);
        return upper.contains("USERNAME_NOT_OCCUPIED")
                || upper.contains("USERNAME_INVALID")
                || upper.contains("CHANNEL_INVALID")
                || upper.contains("CHANNEL_PRIVATE")
                || upper.contains("PEER_ID_INVALID")
                || upper.contains("CHAT_INVALID")
                || upper.contains("CHAT_ID_INVALID");
    }

    private static String formatTlError(Object error) {
        if (error == null) return "null";
        try {
            Field codeF = ReflectHelper.findFieldIfExists(error.getClass(), "code");
            Field textF = ReflectHelper.findFieldIfExists(error.getClass(), "text");
            if (codeF != null && textF != null) {
                codeF.setAccessible(true);
                textF.setAccessible(true);
                return codeF.get(error) + " " + textF.get(error);
            }
        } catch (Throwable ignored) {}
        return error.toString();
    }

    private static int resolveAccountIndex(Object activity) {
        if (activity != null) {
            for (Class<?> c = activity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField("currentAccount");
                    if (f.getType() == int.class && !Modifier.isStatic(f.getModifiers())) {
                        f.setAccessible(true);
                        int acct = f.getInt(activity);
                        if (acct >= 0) return acct;
                    }
                } catch (Throwable ignored) {}
            }
        }
        try {
            return UserConfig.getSelectedAccount();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static long resolveUserId(int account) {
        try {
            UserConfig uc = UserConfig.getInstance(account);
            if (uc != null) {
                long uid = uc.getClientUserId();
                if (uid > 0L) return uid;
            }
        } catch (Throwable ignored) {}
        return account;
    }

    private static Set<String> collectExistingProxyKeys() {
        Set<String> keys = new HashSet<>();
        try {
            Class<?> sharedConfigCls = ClassLoad.getClass(ClassNames.SHARED_CONFIG, Utils.classLoader, false);
            if (sharedConfigCls == null) return keys;
            Field listField = findMappedField(sharedConfigCls, "SharedConfig", "proxyList");
            if (listField == null) return keys;
            Object rawList = listField.get(null);
            if (!(rawList instanceof List)) return keys;

            Class<?> proxyDataCls = ClassLoad.getClass(ClassNames.PROXY_DATA, Utils.classLoader, false);
            List<?> snapshot = new ArrayList<>((List<?>) rawList);
            Field proxyDataField = null;
            Method linkMethod = null;
            boolean probedLinkMethod = false;

            for (Object item : snapshot) {
                if (item == null) continue;
                Object linkHolder = item;
                if (proxyDataCls != null) {
                    if (proxyDataField == null) {
                        proxyDataField = findInstanceFieldOfType(item.getClass(), proxyDataCls);
                    }
                    if (proxyDataField != null) {
                        Object data = proxyDataField.get(item);
                        if (data != null) linkHolder = data;
                    }
                }
                if (!probedLinkMethod) {
                    probedLinkMethod = true;
                    linkMethod = findProxyLinkMethod(linkHolder);
                }
                String dedupKey = null;
                if (linkMethod != null && linkMethod.getDeclaringClass().isInstance(linkHolder)) {
                    Object rawUrl = linkMethod.invoke(linkHolder);
                    if (rawUrl instanceof String) {
                        ScrapedProxy parsed = parseProxyUrl((String) rawUrl);
                        if (parsed != null) dedupKey = parsed.dedupKey();
                    }
                }
                if (dedupKey == null) {
                    dedupKey = extractDedupKeyFromClassicProxyInfo(item);
                }
                if (dedupKey != null) {
                    keys.add(dedupKey);
                }
            }
        } catch (Throwable ignored) {}
        return keys;
    }

    private static Field findInstanceFieldOfType(Class<?> cls, Class<?> targetType) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType() == targetType) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
    }

    private static Method findProxyLinkMethod(Object holder) {
        if (holder == null) return null;
        for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers())
                        || m.getReturnType() != String.class
                        || m.getParameterTypes().length != 0
                        || "toString".equals(m.getName())) {
                    continue;
                }
                try {
                    m.setAccessible(true);
                    Object res = m.invoke(holder);
                    if (res instanceof String && parseProxyUrl((String) res) != null) {
                        return m;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static String extractDedupKeyFromClassicProxyInfo(Object item) {
        try {
            Field addrF = ReflectHelper.findFieldIfExists(item.getClass(), "address");
            Field portF = ReflectHelper.findFieldIfExists(item.getClass(), "port");
            Field secretF = ReflectHelper.findFieldIfExists(item.getClass(), "secret");
            if (addrF == null || portF == null || secretF == null) return null;
            addrF.setAccessible(true);
            portF.setAccessible(true);
            secretF.setAccessible(true);
            Object addr = addrF.get(item);
            Object secret = secretF.get(item);
            int port = portF.getInt(item);
            if (addr instanceof String && secret instanceof String && !((String) addr).isEmpty() && port > 0) {
                String cleanHost = ((String) addr).trim();
                while (cleanHost.endsWith(".")) {
                    cleanHost = cleanHost.substring(0, cleanHost.length() - 1);
                }
                return new ScrapedProxy(cleanHost, port, ((String) secret).trim()).dedupKey();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static int addProxiesToSharedConfig(List<ScrapedProxy> newestFirst) {
        try {
            Class<?> sharedConfigCls = ClassLoad.getClass(ClassNames.SHARED_CONFIG, Utils.classLoader, false);
            Class<?> proxyInfoCls = ClassLoad.getClass(ClassNames.PROXY_INFO, Utils.classLoader, false);
            if (sharedConfigCls == null || proxyInfoCls == null) {
                Logger.w("ProxyScraper: SharedConfig or ProxyInfo class missing");
                return 0;
            }

            Method addProxyMethod = resolveAddProxyMethod(sharedConfigCls, proxyInfoCls);
            if (addProxyMethod == null) {
                Logger.w("ProxyScraper: SharedConfig.addProxy not found");
                return 0;
            }

            // Detect Telegram 13.4+ ProxyData(Uri) vs classic 5-arg ProxyInfo constructor
            Class<?> proxyDataCls = ClassLoad.getClass(ClassNames.PROXY_DATA, Utils.classLoader, false);
            Method parseUriMethod = null;
            Constructor<?> dataCtor = null;
            if (proxyDataCls != null) {
                String parseName = Obfuscate.getMethodName("ProxyData", "parse");
                parseUriMethod = ReflectHelper.findMethodExactIfExists(proxyDataCls, parseName, Uri.class);
                if (parseUriMethod == null) {
                    for (Method m : proxyDataCls.getDeclaredMethods()) {
                        if (Modifier.isStatic(m.getModifiers())
                                && m.getReturnType() == proxyDataCls
                                && m.getParameterTypes().length == 1
                                && m.getParameterTypes()[0] == Uri.class) {
                            parseUriMethod = m;
                            break;
                        }
                    }
                }
                try {
                    dataCtor = proxyInfoCls.getDeclaredConstructor(proxyDataCls);
                    dataCtor.setAccessible(true);
                } catch (NoSuchMethodException ignored) {}
            }

            Constructor<?> classicCtor = null;
            if (dataCtor == null || parseUriMethod == null) {
                try {
                    classicCtor = proxyInfoCls.getDeclaredConstructor(
                            String.class, int.class, String.class, String.class, String.class);
                    classicCtor.setAccessible(true);
                } catch (NoSuchMethodException ignored) {}
            }

            if ((dataCtor == null || parseUriMethod == null) && classicCtor == null) {
                Logger.w("ProxyScraper: no supported ProxyInfo constructor found");
                return 0;
            }

            int added = 0;
            // Iterate oldest-to-newest so SharedConfig.addProxy (which inserts at index 0 on 13.4+)
            // leaves the newest scraped proxies at the very top of the list.
            for (int i = newestFirst.size() - 1; i >= 0; i--) {
                ScrapedProxy sp = newestFirst.get(i);
                try {
                    Object candidate;
                    if (dataCtor != null && parseUriMethod != null) {
                        parseUriMethod.setAccessible(true);
                        Object proxyData = parseUriMethod.invoke(null, Uri.parse(sp.canonicalUrl));
                        if (proxyData == null) continue;
                        candidate = dataCtor.newInstance(proxyData);
                    } else {
                        candidate = classicCtor.newInstance(sp.server, sp.port, "", "", sp.secret);
                    }

                    addProxyMethod.setAccessible(true);
                    Object returned = addProxyMethod.invoke(null, candidate);
                    if (returned == candidate) {
                        added++;
                    }
                } catch (Throwable itemErr) {
                    Logger.w("ProxyScraper: failed adding " + sp.server + ":" + sp.port + " -> " + itemErr);
                }
            }
            return added;
        } catch (Throwable t) {
            Logger.e(t);
            return 0;
        }
    }

    private static void refreshProxyListActivity(Object activity, ActivityState state) {
        try {
            if (cachedUpdateRowsMethod != null && activity != null) {
                cachedUpdateRowsMethod.setAccessible(true);
                if (cachedUpdateRowsMethod.getParameterTypes().length == 2) {
                    cachedUpdateRowsMethod.invoke(activity, Boolean.TRUE, Boolean.FALSE);
                } else {
                    cachedUpdateRowsMethod.invoke(activity, Boolean.TRUE);
                }
                return;
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        refreshRowUi(state, state.scrapeRow);
    }

    private static void refreshRowUi(ActivityState state, int rowPos) {
        if (state == null || rowPos < 0) return;
        // Prefer updating the visible injected View directly to avoid RecyclerView full-relayout flicker
        Object lv = state.getListView();
        Object adapter = state.getListAdapter();
        String expectedKind = rowPos == state.scrapeRow
                ? ROW_KIND_SCRAPE
                : (rowPos == state.cleanDeadRow ? ROW_KIND_CLEAN_DEAD : null);
        if (expectedKind != null && lv instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) lv;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View child = vg.getChildAt(i);
                if (expectedKind.equals(child.getTag(TAG_INJECTED_ROW))) {
                    if (ROW_KIND_SCRAPE.equals(expectedKind)) {
                        bindScrapeRowView(child, state);
                    } else {
                        bindCleanDeadRowView(child, adapter, state);
                    }
                    return;
                }
            }
        }
        if (adapter == null) return;
        try {
            AdapterMethods am = ADAPTER_METHOD_CACHE.get(adapter.getClass());
            if (am != null && am.notifyItemChanged != null) {
                am.notifyItemChanged.invoke(adapter, rowPos);
                return;
            }
            invokeNotifyDataSetChanged(adapter);
        } catch (Throwable ignored) {}
    }

    private static Context resolveToastContext(ActivityState state) {
        if (state != null) {
            Object lv = state.getListView();
            if (lv instanceof View) {
                Context c = ((View) lv).getContext();
                if (c != null) return c;
            }
        }
        Context act = Utils.getCurrentActivity();
        return act != null ? act : ApplicationLoaderHook.getApplicationContext();
    }

    private static void showToast(Context ctx, String msg) {
        if (ctx == null || msg == null || msg.isEmpty()) return;
        try {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    // -------------------------------------------------------------------------
    // Pure proxy selection (round-robin / sequential), message-graph & URL extractor
    // -------------------------------------------------------------------------

    /**
     * Selects up to {@code maxCount} brand-new proxies (excluding any already present in
     * {@code existingProxyKeys} and deduplicating across channels) using either round-robin
     * interleaving or sequential channel priority.
     */
    static List<ScrapedProxy> selectProxies(
            List<List<ScrapedProxy>> perChannelLists,
            Set<String> existingProxyKeys,
            int maxCount,
            int fetchMode) {
        if (perChannelLists == null || perChannelLists.isEmpty() || maxCount <= 0) {
            return Collections.emptyList();
        }
        Set<String> existing = existingProxyKeys != null ? existingProxyKeys : Collections.emptySet();
        Set<String> seen = new HashSet<>();
        List<ScrapedProxy> out = new ArrayList<>(Math.min(maxCount, 64));

        if (ProxyScraperConfig.sanitizeFetchMode(fetchMode) == ProxyScraperConfig.MODE_SEQUENTIAL) {
            for (List<ScrapedProxy> list : perChannelLists) {
                if (list == null) continue;
                for (ScrapedProxy sp : list) {
                    if (sp == null) continue;
                    String key = sp.dedupKey();
                    if (existing.contains(key) || !seen.add(key)) continue;
                    out.add(sp);
                    if (out.size() >= maxCount) return out;
                }
            }
            return out;
        }

        // MODE_ROUND_ROBIN: take one fresh proxy from each channel per round so every source contributes
        int n = perChannelLists.size();
        int[] cursors = new int[n];
        while (out.size() < maxCount) {
            boolean progressed = false;
            for (int c = 0; c < n && out.size() < maxCount; c++) {
                List<ScrapedProxy> list = perChannelLists.get(c);
                if (list == null) continue;
                while (cursors[c] < list.size()) {
                    ScrapedProxy sp = list.get(cursors[c]++);
                    if (sp == null) continue;
                    String key = sp.dedupKey();
                    if (existing.contains(key) || !seen.add(key)) continue;
                    out.add(sp);
                    progressed = true;
                    break;
                }
            }
            if (!progressed) break;
        }
        return out;
    }

    /**
     * Extracts proxy URLs from MTProto {@code messages.getHistory} message objects (already
     * ordered newest-first). Walks nested {@code reply_markup} inline keyboard buttons,
     * {@code entities}, and message text without depending on obfuscated field names.
     */
    static List<ScrapedProxy> extractProxiesFromMessages(List<?> messages, int maxCount) {
        if (messages == null || messages.isEmpty() || maxCount <= 0) {
            return Collections.emptyList();
        }
        LinkedHashMap<String, ScrapedProxy> unique = new LinkedHashMap<>();
        IdentityHashMap<Object, Boolean> visited = new IdentityHashMap<>();
        List<String> rawUrls = new ArrayList<>();

        for (Object msg : messages) {
            if (msg == null) continue;
            rawUrls.clear();
            collectProxyUrlsFromObject(msg, 0, visited, rawUrls);
            for (String url : rawUrls) {
                ScrapedProxy parsed = parseProxyUrl(url);
                if (parsed == null) continue;
                String key = parsed.dedupKey();
                if (!unique.containsKey(key)) {
                    unique.put(key, parsed);
                    if (unique.size() >= maxCount) {
                        return new ArrayList<>(unique.values());
                    }
                }
            }
        }
        return new ArrayList<>(unique.values());
    }

    private static void collectProxyUrlsFromObject(
            Object obj, int depth, IdentityHashMap<Object, Boolean> visited, List<String> out) {
        if (obj == null || depth > MAX_WALK_DEPTH) return;

        if (obj instanceof CharSequence) {
            String s = obj.toString();
            if (s.indexOf('?') >= 0) {
                Matcher m = PROXY_LINK_PATTERN.matcher(s);
                while (m.find()) {
                    out.add(m.group());
                }
            }
            return;
        }

        Class<?> cls = obj.getClass();
        if (cls.isPrimitive() || obj instanceof Number || obj instanceof Boolean || obj instanceof Character) {
            return;
        }
        if (visited.put(obj, Boolean.TRUE) != null) return;

        if (obj instanceof Collection) {
            int count = 0;
            for (Object elem : (Collection<?>) obj) {
                if (count++ >= MAX_WALK_ELEMENTS) break;
                collectProxyUrlsFromObject(elem, depth, visited, out);
            }
            return;
        }
        if (cls.isArray()) {
            if (cls.getComponentType() != null && cls.getComponentType().isPrimitive()) return;
            int len = Math.min(Array.getLength(obj), MAX_WALK_ELEMENTS);
            for (int i = 0; i < len; i++) {
                collectProxyUrlsFromObject(Array.get(obj, i), depth, visited, out);
            }
            return;
        }

        String pkg = cls.getName();
        if (pkg.startsWith("java.") || pkg.startsWith("javax.") || pkg.startsWith("android.")) {
            return;
        }

        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            String cn = c.getName();
            if (cn.startsWith("java.") || cn.startsWith("javax.") || cn.startsWith("android.")) break;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> ft = f.getType();
                if (ft.isPrimitive() || ft == byte[].class || ft == int[].class || ft == long[].class) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object val = f.get(obj);
                    if (val != null) {
                        collectProxyUrlsFromObject(val, depth + 1, visited, out);
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    static ScrapedProxy parseProxyUrl(String url) {
        if (url == null || url.isEmpty()) return null;
        int q = url.indexOf('?');
        if (q < 0 || q + 1 >= url.length()) return null;
        String query = url.substring(q + 1);
        int hash = query.indexOf('#');
        if (hash >= 0) query = query.substring(0, hash);

        String server = null;
        String portStr = null;
        String secret = null;

        String[] pairs = query.split("&");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String k = percentDecode(pair.substring(0, eq)).trim().toLowerCase(Locale.US);
            String v = percentDecode(pair.substring(eq + 1)).trim();
            if ("server".equals(k) || ("host".equals(k) && server == null)) {
                server = v;
            } else if ("port".equals(k)) {
                portStr = v;
            } else if ("secret".equals(k)) {
                secret = v;
            }
        }

        if (server == null || portStr == null || secret == null) return null;

        // Strip trailing DNS root dot (e.g. "example.co.uk.") for clean host resolution & dedup
        while (server.endsWith(".")) {
            server = server.substring(0, server.length() - 1);
        }
        if (server.isEmpty() || server.length() > 253 || containsWhitespaceOrControl(server)) {
            return null;
        }

        int port;
        try {
            port = Integer.parseInt(portStr);
        } catch (NumberFormatException ignored) {
            return null;
        }
        if (port < 1 || port > 65535) return null;

        if (secret.length() < 8 || containsWhitespaceOrControl(secret)) {
            return null;
        }
        return new ScrapedProxy(server, port, secret);
    }

    /**
     * Decodes {@code %XX} UTF-8 sequences without converting {@code '+'} into spaces
     * (preserving standard base64 MTProto secrets).
     */
    static String percentDecode(String s) {
        if (s == null || s.indexOf('%') < 0) return s != null ? s : "";
        byte[] buf = new byte[s.length()];
        int len = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    buf[len++] = (byte) ((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            if (len + utf8.length > buf.length) {
                byte[] grown = new byte[Math.max(buf.length * 2, len + utf8.length)];
                System.arraycopy(buf, 0, grown, 0, len);
                buf = grown;
            }
            System.arraycopy(utf8, 0, buf, len, utf8.length);
            len += utf8.length;
        }
        return new String(buf, 0, len, StandardCharsets.UTF_8);
    }

    private static String percentEncode(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~') {
                sb.append((char) c);
            } else {
                sb.append(String.format(Locale.US, "%%%02X", c));
            }
        }
        return sb.toString();
    }

    private static boolean containsWhitespaceOrControl(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x20 || c == 0x7F) return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Reflection helpers (obfuscated + unobfuscated clients)
    // -------------------------------------------------------------------------

    private static Field findMappedField(Class<?> cls, String ownerKey, String logicalName) {
        String mapped = Obfuscate.getFieldName(ownerKey, logicalName);
        Field f = ReflectHelper.findFieldIfExists(cls, mapped);
        if (f == null && !logicalName.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, logicalName);
        }
        if (f != null) {
            f.setAccessible(true);
        }
        return f;
    }

    private static long readLongField(Object obj, String ownerKey, String logicalName) {
        Field f = findMappedField(obj.getClass(), ownerKey, logicalName);
        if (f != null && f.getType() == long.class) {
            try {
                return f.getLong(obj);
            } catch (Throwable ignored) {}
        }
        return 0L;
    }

    private static String readStringField(Object obj, String ownerKey, String logicalName) {
        Field f = findMappedField(obj.getClass(), ownerKey, logicalName);
        if (f != null && f.getType() == String.class) {
            try {
                Object v = f.get(obj);
                return v instanceof String ? (String) v : null;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static boolean writeLongField(Object obj, String ownerKey, String logicalName, long value) {
        Field f = findMappedField(obj.getClass(), ownerKey, logicalName);
        if (f != null && f.getType() == long.class) {
            try {
                f.setLong(obj, value);
                return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private static ActivityState getOrCreateState(Object activity) {
        synchronized (ACTIVITY_STATES) {
            ActivityState s = ACTIVITY_STATES.get(activity);
            if (s == null) {
                s = new ActivityState();
                ACTIVITY_STATES.put(activity, s);
            }
            return s;
        }
    }

    static Method resolveCreateViewMethod(Class<?> proxyListCls) {
        String mapped = Obfuscate.getMethodName("BaseFragment", "createView");
        if (mapped != null && !mapped.isEmpty()) {
            Method m = ReflectHelper.findMethodExactIfExists(proxyListCls, mapped, Context.class);
            if (m != null && View.class.isAssignableFrom(m.getReturnType())) return m;
        }
        if (!"createView".equals(mapped)) {
            Method m = ReflectHelper.findMethodExactIfExists(proxyListCls, "createView", Context.class);
            if (m != null && View.class.isAssignableFrom(m.getReturnType())) return m;
        }
        // Fallback: single declared non-static (Context) -> View method on ProxyListActivity
        Method single = null;
        for (Method cand : proxyListCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(cand.getModifiers())
                    && View.class.isAssignableFrom(cand.getReturnType())
                    && cand.getParameterTypes().length == 1
                    && cand.getParameterTypes()[0] == Context.class) {
                if (single != null) return null;
                single = cand;
            }
        }
        return single;
    }

    static Method resolveUpdateRowsMethod(Class<?> proxyListCls) {
        String mapped = Obfuscate.getMethodName("ProxyListActivity", "updateRows");
        Method m = ReflectHelper.findMethodExactIfExists(proxyListCls, mapped, boolean.class);
        if (m != null) return m;
        m = ReflectHelper.findMethodExactIfExists(proxyListCls, mapped, boolean.class, boolean.class);
        if (m != null) return m;
        if (!"updateRows".equals(mapped)) {
            m = ReflectHelper.findMethodExactIfExists(proxyListCls, "updateRows", boolean.class);
            if (m != null) return m;
            m = ReflectHelper.findMethodExactIfExists(proxyListCls, "updateRows", boolean.class, boolean.class);
            if (m != null) return m;
        }
        // Fallback: single instance void(boolean) method, then single instance void(boolean, boolean) method
        Method single1 = null;
        boolean ambig1 = false;
        Method single2 = null;
        boolean ambig2 = false;
        for (Method cand : proxyListCls.getDeclaredMethods()) {
            if (Modifier.isStatic(cand.getModifiers()) || cand.getReturnType() != void.class) continue;
            Class<?>[] p = cand.getParameterTypes();
            if (p.length == 1 && p[0] == boolean.class) {
                if (single1 != null) ambig1 = true;
                else single1 = cand;
            } else if (p.length == 2 && p[0] == boolean.class && p[1] == boolean.class) {
                if (single2 != null) ambig2 = true;
                else single2 = cand;
            }
        }
        if (single1 != null && !ambig1) return single1;
        if (single2 != null && !ambig2) return single2;
        return null;
    }

    private static List<Field> resolveRowFields(Class<?> proxyListCls) {
        List<Field> out = new ArrayList<>();
        String mapped = Obfuscate.getFieldName("ProxyListActivity", "rowFields");
        if (mapped != null && !mapped.isEmpty() && !"rowFields".equals(mapped)) {
            for (String name : mapped.split(",")) {
                String trimmed = name.trim();
                if (trimmed.isEmpty()) continue;
                Field f = ReflectHelper.findFieldIfExists(proxyListCls, trimmed);
                if (f != null && f.getType() == int.class && !Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true);
                    out.add(f);
                }
            }
        }
        if (!out.isEmpty()) return out;

        // Unobfuscated client fallback: all non-static int fields named "rowCount" or ending with "Row"
        for (Field f : proxyListCls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) continue;
            String n = f.getName();
            if ("rowCount".equals(n) || n.endsWith("Row")) {
                f.setAccessible(true);
                out.add(f);
            }
        }
        return out;
    }

    private static Field resolveNamedIntField(Class<?> cls, String logicalName) {
        Field f = findMappedField(cls, "ProxyListActivity", logicalName);
        return (f != null && f.getType() == int.class) ? f : null;
    }

    private static int readUseProxyRow(Object activity) {
        if (cachedUseProxyRowField != null) {
            try {
                return cachedUseProxyRowField.getInt(activity);
            } catch (Throwable ignored) {}
        }
        // Fallback: useProxyRow is always the unique row field set to 0
        for (Field f : cachedRowFields) {
            try {
                if (f.getInt(activity) == 0) {
                    cachedUseProxyRowField = f;
                    return 0;
                }
            } catch (Throwable ignored) {}
        }
        return 0;
    }

    private static int readProxyAddRow(Object activity) {
        if (cachedProxyAddRowField != null) {
            try {
                return cachedProxyAddRowField.getInt(activity);
            } catch (Throwable ignored) {}
        }
        return -1;
    }

    private static Object findListView(Object activity) {
        Field f = findMappedField(activity.getClass(), "ProxyListActivity", "listView");
        if (f != null) {
            try {
                Object v = f.get(activity);
                if (v != null) return v;
            } catch (Throwable ignored) {}
        }
        Class<?> rvCls = ReflectHelper.findClassIfExists(
                "androidx.recyclerview.widget.RecyclerView", Utils.classLoader);
        if (rvCls != null) {
            for (Field cand : activity.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(cand.getModifiers())) continue;
                if (rvCls.isAssignableFrom(cand.getType())) {
                    try {
                        cand.setAccessible(true);
                        Object v = cand.get(activity);
                        if (v != null) return v;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static Object findListAdapter(Object activity) {
        Field f = findMappedField(activity.getClass(), "ProxyListActivity", "listAdapter");
        if (f != null) {
            try {
                Object v = f.get(activity);
                if (v != null) return v;
            } catch (Throwable ignored) {}
        }
        for (Field cand : activity.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(cand.getModifiers())) continue;
            Class<?> t = cand.getType();
            if (t.isPrimitive() || t == ArrayList.class || View.class.isAssignableFrom(t)) continue;
            if (hasMethodSignature(t, int.class, int.class) && hasMethodSignature(t, long.class, int.class)) {
                try {
                    cand.setAccessible(true);
                    Object v = cand.get(activity);
                    if (v != null) return v;
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static AdapterMethods resolveAdapterMethods(Class<?> adapterCls) {
        AdapterMethods am = new AdapterMethods();
        Class<?> selAdapterCls = adapterCls.getSuperclass();
        Class<?> rvAdapterCls = selAdapterCls != null ? selAdapterCls.getSuperclass() : null;

        // 1. getItemViewType(int) -> int (unique (int)->int on RecyclerView.Adapter)
        am.getItemViewType = findOverrideOfSuper(adapterCls, rvAdapterCls, "getItemViewType", int.class, int.class);
        // 2. getItemId(int) -> long (unique (int)->long on RecyclerView.Adapter)
        am.getItemId = findOverrideOfSuper(adapterCls, rvAdapterCls, "getItemId", long.class, int.class);
        // 3. isEnabled(ViewHolder) -> boolean (sole method declared on SelectionAdapter)
        if (selAdapterCls != null) {
            for (Method m : selAdapterCls.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers())
                        && m.getReturnType() == boolean.class
                        && m.getParameterTypes().length == 1
                        && !m.getParameterTypes()[0].isPrimitive()) {
                    Method impl = ReflectHelper.findMethodExactIfExists(
                            adapterCls, m.getName(), (Object[]) m.getParameterTypes());
                    if (impl != null) {
                        am.isEnabled = impl;
                        break;
                    }
                }
            }
        }
        // 4. onBindViewHolder(ViewHolder, int) -> void (unique (VH, int)->void on RecyclerView.Adapter)
        Class<?> vhCls = am.isEnabled != null ? am.isEnabled.getParameterTypes()[0] : null;
        if (vhCls != null) {
            am.onBindViewHolder = findOverrideOfSuper(
                    adapterCls, rvAdapterCls, "onBindViewHolder", void.class, vhCls, int.class);
        }
        // 5. notifyDataSetChanged() -> void (unique ()->void on RecyclerView.Adapter)
        if (rvAdapterCls != null) {
            Method named = ReflectHelper.findMethodExactIfExists(rvAdapterCls, "notifyDataSetChanged");
            if (named != null) {
                am.notifyDataSetChanged = named;
            } else {
                for (Method m : rvAdapterCls.getDeclaredMethods()) {
                    if (!Modifier.isStatic(m.getModifiers())
                            && m.getReturnType() == void.class
                            && m.getParameterTypes().length == 0) {
                        am.notifyDataSetChanged = m;
                        break;
                    }
                }
            }
            Method namedChanged = ReflectHelper.findMethodExactIfExists(rvAdapterCls, "notifyItemChanged", int.class);
            if (namedChanged != null) {
                am.notifyItemChanged = namedChanged;
            }
        }
        if (am.getItemViewType != null) am.getItemViewType.setAccessible(true);
        if (am.getItemId != null) am.getItemId.setAccessible(true);
        if (am.isEnabled != null) am.isEnabled.setAccessible(true);
        if (am.onBindViewHolder != null) am.onBindViewHolder.setAccessible(true);
        if (am.notifyDataSetChanged != null) am.notifyDataSetChanged.setAccessible(true);
        if (am.notifyItemChanged != null) am.notifyItemChanged.setAccessible(true);
        return am;
    }

    private static Method findOverrideOfSuper(
            Class<?> subCls, Class<?> superCls, String preferredName, Class<?> retType, Class<?>... params) {
        Method named = ReflectHelper.findMethodExactIfExists(subCls, preferredName, (Object[]) params);
        if (named != null && named.getReturnType() == retType) return named;

        Class<?> scan = superCls != null ? superCls : subCls;
        for (Method m : scan.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != retType) continue;
            if (!sameParams(m.getParameterTypes(), params)) continue;
            Method impl = ReflectHelper.findMethodExactIfExists(subCls, m.getName(), (Object[]) params);
            if (impl != null && impl.getReturnType() == retType) {
                return impl;
            }
        }
        return null;
    }

    private static void invokeNotifyDataSetChanged(Object adapter) {
        try {
            AdapterMethods am = ADAPTER_METHOD_CACHE.get(adapter.getClass());
            if (am == null) {
                am = resolveAdapterMethods(adapter.getClass());
                ADAPTER_METHOD_CACHE.put(adapter.getClass(), am);
            }
            if (am.notifyDataSetChanged != null) {
                am.notifyDataSetChanged.invoke(adapter);
            }
        } catch (Throwable ignored) {}
    }

    private static Method resolveAddProxyMethod(Class<?> sharedConfigCls, Class<?> proxyInfoCls) {
        String mapped = Obfuscate.getMethodName("SharedConfig", "addProxy");
        Method m = ReflectHelper.findMethodExactIfExists(sharedConfigCls, mapped, proxyInfoCls);
        if (m != null && Modifier.isStatic(m.getModifiers())) return m;
        if (!"addProxy".equals(mapped)) {
            m = ReflectHelper.findMethodExactIfExists(sharedConfigCls, "addProxy", proxyInfoCls);
            if (m != null && Modifier.isStatic(m.getModifiers())) return m;
        }
        for (Method cand : sharedConfigCls.getDeclaredMethods()) {
            if (Modifier.isStatic(cand.getModifiers())
                    && cand.getReturnType() == proxyInfoCls
                    && cand.getParameterTypes().length == 1
                    && cand.getParameterTypes()[0] == proxyInfoCls) {
                return cand;
            }
        }
        return null;
    }

    private static Method resolveDeleteProxyMethod(Class<?> sharedConfigCls, Class<?> proxyInfoCls) {
        String mapped = Obfuscate.getMethodName("SharedConfig", "deleteProxy");
        Method m = ReflectHelper.findMethodExactIfExists(sharedConfigCls, mapped, proxyInfoCls);
        if (m != null && Modifier.isStatic(m.getModifiers())) return m;
        if (!"deleteProxy".equals(mapped)) {
            m = ReflectHelper.findMethodExactIfExists(sharedConfigCls, "deleteProxy", proxyInfoCls);
            if (m != null && Modifier.isStatic(m.getModifiers())) return m;
        }
        for (Method cand : sharedConfigCls.getDeclaredMethods()) {
            if (Modifier.isStatic(cand.getModifiers())
                    && cand.getReturnType() == void.class
                    && cand.getParameterTypes().length == 1
                    && cand.getParameterTypes()[0] == proxyInfoCls) {
                return cand;
            }
        }
        return null;
    }

    private static View extractViewHolderItemView(Object holder) {
        if (holder == null) return null;
        for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType() == View.class) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(holder);
                        if (v instanceof View) return (View) v;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static TextView findFirstTextView(View root) {
        if (root instanceof TextView) return (TextView) root;
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                TextView found = findFirstTextView(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Method findMethodByParamTypes(Class<?> cls, Class<?>... paramTypes) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
                if (sameParams(m.getParameterTypes(), paramTypes)) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static boolean hasMethodSignature(Class<?> cls, Class<?> retType, Class<?>... params) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers())
                        && m.getReturnType() == retType
                        && sameParams(m.getParameterTypes(), params)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean sameParams(Class<?>[] a, Class<?>[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) return false;
        }
        return true;
    }
}
