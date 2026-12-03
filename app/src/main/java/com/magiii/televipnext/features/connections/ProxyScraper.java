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
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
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
 * Adds a one-tap "Scrape Proxies" row right below "Use Proxy" in Telegram's Proxy Settings
 * ({@code ProxyListActivity}) to fetch the latest MTProto proxies directly from
 * {@code @ProxyMTProto} via Telegram's native MTProto API ({@code contacts.resolveUsername}
 * + {@code messages.getHistory}), deduplicate them, and add them straight into {@code SharedConfig}.
 */
public final class ProxyScraper {

    public static final String CHANNEL_USERNAME = "ProxyMTProto";
    public static final String CHANNEL_HANDLE = "@ProxyMTProto";
    public static final int HISTORY_LIMIT = 20;
    public static final int MAX_IMPORT_PER_SCRAPE = 30;

    private static final long SCRAPE_STABLE_ID = 0x54565052L;
    private static final int TAG_SCRAPE_ROW = 0x54565052;
    private static final long REQUEST_TIMEOUT_MS = 15_000L;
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
    private static final Map<Integer, ResolvedChannel> CHANNEL_CACHE =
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

    private static final class ResolvedChannel {
        final long channelId;
        final long accessHash;

        ResolvedChannel(long channelId, long accessHash) {
            this.channelId = channelId;
            this.accessHash = accessHash;
        }
    }

    private static final class ActivityState {
        volatile int useProxyRow = 0;
        volatile int scrapeRow = -1;
        volatile boolean scraping = false;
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
        final Object connMgr;
        final WeakReference<Object> activityRef;
        final ActivityState state;
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final AtomicBoolean completed = new AtomicBoolean(false);
        final AtomicInteger activeReqId = new AtomicInteger(0);
        final Runnable timeoutTask;

        ScrapeSession(int account, Object connMgr, Object activity, ActivityState state) {
            this.account = account;
            this.connMgr = connMgr;
            this.activityRef = new WeakReference<>(activity);
            this.state = state;
            this.timeoutTask = () -> {
                if (!completed.compareAndSet(false, true)) return;
                cancelMtprotoRequest(connMgr, activeReqId.get());
                finishUiWithToast(Translator.get(Keys.ProxyScraperFailed));
            };
        }

        void fail() {
            mainHandler.post(() -> {
                if (!completed.compareAndSet(false, true)) return;
                mainHandler.removeCallbacks(timeoutTask);
                finishUiWithToast(Translator.get(Keys.ProxyScraperFailed));
            });
        }

        void finishUiWithToast(String toastMsg) {
            state.scraping = false;
            refreshScrapeRowUi(state);
            showToast(resolveToastContext(state), toastMsg);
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
        if (!ConfigPreferences.isInitialized()) return true;
        if (!ConfigPreferences.contains(Keys.ProxyScraper)) return true;
        return ConfigPreferences.getBoolean(Keys.ProxyScraper);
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
                    return;
                }

                int useRow = readUseProxyRow(activity);
                if (useRow < 0) {
                    state.scrapeRow = -1;
                    return;
                }

                // Shift every row/count field after useProxyRow down by +1 to make room for scrapeRow
                for (Field f : cachedRowFields) {
                    if (f.equals(cachedUseProxyRowField)) continue;
                    try {
                        int val = f.getInt(activity);
                        if (val > useRow) {
                            f.setInt(activity, val + 1);
                        }
                    } catch (Throwable ignored) {}
                }

                state.useProxyRow = useRow;
                state.scrapeRow = useRow + 1;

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
        Method createView = ReflectHelper.findMethodExactIfExists(proxyListCls, "createView", Context.class);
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
                    }
                } catch (Throwable t) {
                    Logger.e(t);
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
                    if (pos == state.scrapeRow) {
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
                    if (itemView != null && Boolean.TRUE.equals(itemView.getTag(TAG_SCRAPE_ROW))) {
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
                        if (itemView != null) itemView.setTag(TAG_SCRAPE_ROW, null);
                        return;
                    }
                    int pos = (Integer) param.args[1];
                    if (pos == state.scrapeRow) {
                        if (itemView != null) {
                            itemView.setTag(TAG_SCRAPE_ROW, Boolean.TRUE);
                            boolean showDivider = shouldShowScrapeRowDivider(param.thisObject, state);
                            bindScrapeCell(itemView, state, showDivider);
                        }
                        param.setResult(null);
                    } else if (itemView != null) {
                        itemView.setTag(TAG_SCRAPE_ROW, null);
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

    private static boolean shouldShowScrapeRowDivider(Object adapter, ActivityState state) {
        try {
            AdapterMethods am = ADAPTER_METHOD_CACHE.get(adapter.getClass());
            if (am == null || am.getItemViewType == null) return false;
            int nextRow = state.scrapeRow + 1;
            Object useType = am.getItemViewType.invoke(adapter, state.useProxyRow);
            Object nextType = am.getItemViewType.invoke(adapter, nextRow);
            // If row below scrapeRow is another switch row (Auto-Switch Proxy), show divider inside same card
            return useType != null && useType.equals(nextType);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void bindScrapeCell(View cell, ActivityState state, boolean divider) {
        try {
            String title = Translator.get(Keys.ProxyScraperRowTitle);
            String value = state.scraping
                    ? Translator.get(Keys.ProxyScraperFetching)
                    : CHANNEL_HANDLE;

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
                set2.invoke(cell, title + " (" + value + ")", divider);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void ensureUseProxyDivider(View checkCell, TextView titleTv) {
        try {
            CharSequence title = titleTv != null ? titleTv.getText() : null;
            if (title == null) return;

            boolean checked = false;
            Method getCheckBox = ReflectHelper.findMethodExactIfExists(checkCell.getClass(), "getCheckBox");
            if (getCheckBox != null) {
                Object sw = getCheckBox.invoke(checkCell);
                if (sw != null) {
                    Method isChecked = ReflectHelper.findMethodExactIfExists(sw.getClass(), "isChecked");
                    if (isChecked != null) {
                        Object res = isChecked.invoke(sw);
                        if (res instanceof Boolean) checked = (Boolean) res;
                    }
                }
            }

            Method setTextAndCheck = findMethodByParamTypes(
                    checkCell.getClass(), CharSequence.class, boolean.class, boolean.class);
            if (setTextAndCheck != null) {
                setTextAndCheck.invoke(checkCell, title, checked, true);
            }
        } catch (Throwable ignored) {}
    }

    private static void wrapItemClickListener(Object listView, Object activity, ActivityState state) {
        try {
            Method getter = ReflectHelper.findMethodExactIfExists(listView.getClass(), "getOnItemClickListener");
            if (getter == null) return;
            Object origListener = getter.invoke(listView);
            if (origListener == null) return;

            Class<?> listenerIface = getter.getReturnType();
            if (!listenerIface.isInterface()) return;

            Method setter = ReflectHelper.findMethodExactIfExists(
                    listView.getClass(), "setOnItemClickListener", listenerIface);
            if (setter == null) return;

            Object proxy = Proxy.newProxyInstance(
                    listenerIface.getClassLoader(),
                    new Class<?>[]{listenerIface},
                    (p, method, args) -> {
                        if (args != null && isEnabled() && state.scrapeRow >= 0) {
                            Integer clickedPos = null;
                            for (Object a : args) {
                                if (a instanceof Integer) {
                                    clickedPos = (Integer) a;
                                    break;
                                }
                            }
                            if (clickedPos != null && clickedPos == state.scrapeRow) {
                                onScrapeClicked(activity, state);
                                return null;
                            }
                        }
                        return method.invoke(origListener, args);
                    });
            setter.invoke(listView, proxy);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // Native MTProto scrape (@ProxyMTProto via resolveUsername + getHistory)
    // -------------------------------------------------------------------------

    private static void onScrapeClicked(Object activity, ActivityState state) {
        if (state.scraping) return;
        int account = resolveAccountIndex(activity);
        Object connMgr = getConnectionsManagerInstance(account);
        if (connMgr == null) {
            showToast(resolveToastContext(state), Translator.get(Keys.ProxyScraperFailed));
            return;
        }

        state.scraping = true;
        refreshScrapeRowUi(state);

        ScrapeSession session = new ScrapeSession(account, connMgr, activity, state);
        session.mainHandler.postDelayed(session.timeoutTask, REQUEST_TIMEOUT_MS);

        ResolvedChannel cached = CHANNEL_CACHE.get(account);
        if (cached != null) {
            fetchChannelHistory(session, cached, true);
        } else {
            resolveChannelAndFetch(session);
        }
    }

    private static void resolveChannelAndFetch(ScrapeSession session) {
        try {
            Object req = buildResolveUsernameRequest(CHANNEL_USERNAME);
            if (req == null) {
                Logger.w("ProxyScraper: failed building TL_contacts_resolveUsername");
                session.fail();
                return;
            }
            Object delegate = RequestDelegate.run((response, error) -> {
                if (session.completed.get()) return;
                if (error != null || response == null) {
                    Logger.w("ProxyScraper: resolveUsername failed: " + formatTlError(error));
                    session.fail();
                    return;
                }
                ResolvedChannel channel = extractChannelFromResolvedPeer(response);
                if (channel == null) {
                    Logger.w("ProxyScraper: could not extract channel from resolvedPeer");
                    session.fail();
                    return;
                }
                CHANNEL_CACHE.put(session.account, channel);
                fetchChannelHistory(session, channel, false);
            });
            int reqId = sendMtprotoRequest(session.connMgr, req, delegate);
            if (reqId < 0) {
                session.fail();
            } else {
                session.activeReqId.set(reqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            session.fail();
        }
    }

    private static void fetchChannelHistory(
            ScrapeSession session, ResolvedChannel channel, boolean allowCacheRetry) {
        try {
            Object req = buildGetHistoryRequest(channel.channelId, channel.accessHash, HISTORY_LIMIT);
            if (req == null) {
                Logger.w("ProxyScraper: failed building TL_messages_getHistory");
                session.fail();
                return;
            }
            Object delegate = RequestDelegate.run((response, error) -> {
                if (session.completed.get()) return;
                if (error != null || response == null) {
                    if (allowCacheRetry) {
                        CHANNEL_CACHE.remove(session.account);
                        resolveChannelAndFetch(session);
                        return;
                    }
                    Logger.w("ProxyScraper: getHistory failed: " + formatTlError(error));
                    session.fail();
                    return;
                }

                List<?> messages = extractMessagesList(response);
                List<ScrapedProxy> scraped = extractProxiesFromMessages(messages, MAX_IMPORT_PER_SCRAPE);

                session.mainHandler.post(() -> {
                    if (!session.completed.compareAndSet(false, true)) return;
                    session.mainHandler.removeCallbacks(session.timeoutTask);
                    if (scraped.isEmpty()) {
                        session.finishUiWithToast(Translator.get(Keys.ProxyScraperEmpty));
                        return;
                    }

                    session.state.scraping = false;
                    int added = addProxiesToSharedConfig(scraped);
                    Object act = session.activityRef.get();
                    Object lv = session.state.getListView();
                    if (act != null && lv instanceof View && ((View) lv).isAttachedToWindow()) {
                        refreshProxyListActivity(act, session.state);
                    }

                    String toast = added > 0
                            ? String.format(Locale.getDefault(), Translator.get(Keys.ProxyScraperAdded), added)
                            : Translator.get(Keys.ProxyScraperUpToDate);
                    showToast(resolveToastContext(session.state), toast);
                });
            });
            int reqId = sendMtprotoRequest(session.connMgr, req, delegate);
            if (reqId < 0) {
                session.fail();
            } else {
                session.activeReqId.set(reqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            session.fail();
        }
    }

    private static Object buildResolveUsernameRequest(String username) {
        try {
            Class<?> cls = ClassLoad.getClass(ClassNames.TL_CONTACTS_RESOLVE_USERNAME, Utils.classLoader, false);
            if (cls == null) return null;
            Object req = cls.getDeclaredConstructor().newInstance();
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
            return new ResolvedChannel(id, accessHash);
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

            Object inputPeer = inputPeerCls.getDeclaredConstructor().newInstance();
            if (!writeLongField(inputPeer, "TLRPC$InputPeer", "channel_id", channelId)) return null;
            writeLongField(inputPeer, "TLRPC$InputPeer", "access_hash", accessHash);

            Object req = reqCls.getDeclaredConstructor().newInstance();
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
                cachedUpdateRowsMethod.invoke(activity, Boolean.TRUE);
                return;
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        refreshScrapeRowUi(state);
    }

    private static void refreshScrapeRowUi(ActivityState state) {
        Object adapter = state != null ? state.getListAdapter() : null;
        if (adapter == null) return;
        try {
            AdapterMethods am = ADAPTER_METHOD_CACHE.get(adapter.getClass());
            if (am != null && am.notifyItemChanged != null && state.scrapeRow >= 0) {
                am.notifyItemChanged.invoke(adapter, state.scrapeRow);
                return;
            }
            invokeNotifyDataSetChanged(adapter);
        } catch (Throwable ignored) {}
    }

    private static Context resolveToastContext(ActivityState state) {
        Object lv = state != null ? state.getListView() : null;
        if (lv instanceof View) {
            Context c = ((View) lv).getContext();
            if (c != null) return c;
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
    // Pure MTProto message-graph & proxy URL extractor (unit-tested on JVM)
    // -------------------------------------------------------------------------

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

    private static Method resolveUpdateRowsMethod(Class<?> proxyListCls) {
        String mapped = Obfuscate.getMethodName("ProxyListActivity", "updateRows");
        Method m = ReflectHelper.findMethodExactIfExists(proxyListCls, mapped, boolean.class);
        if (m != null) return m;
        if (!"updateRows".equals(mapped)) {
            m = ReflectHelper.findMethodExactIfExists(proxyListCls, "updateRows", boolean.class);
            if (m != null) return m;
        }
        // Fallback: single instance void(boolean) method on ProxyListActivity
        Method single = null;
        for (Method cand : proxyListCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(cand.getModifiers())
                    && cand.getReturnType() == void.class
                    && cand.getParameterTypes().length == 1
                    && cand.getParameterTypes()[0] == boolean.class) {
                if (single != null) return null;
                single = cand;
            }
        }
        return single;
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
