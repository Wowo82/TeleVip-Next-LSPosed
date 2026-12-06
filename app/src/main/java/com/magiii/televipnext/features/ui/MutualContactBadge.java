package com.magiii.televipnext.features.ui;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ReplacementSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.features.stories.DisableStories;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.SimpleTextView;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.MessagesController;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.ui.ChatActivity;
import com.magiii.televipnext.virtuals.ui.ProfileActivity;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Displays a two-way mutual contact indicator ({@code ⇄}) across Chat List / Search
 * ({@code StoriesUtilities.drawAvatarWithStory}), Contacts / Member lists ({@code UserCell}),
 * Chat Screen headers ({@code ChatActivity} / {@code ChatAvatarContainer}), and User Profiles
 * ({@code ProfileActivity}) whenever {@code TLRPC$User.mutual_contact} is true.
 */
public class MutualContactBadge {

    private static final int BADGE_BLUE = 0xFF2AABEE;
    private static final int RING_LIGHT = 0xFFFFFFFF;
    private static final int RING_DARK = 0xFF1D2733;
    private static final int PILL_BORDER_COLOR = 0x40FFFFFF;

    private static final float AVATAR_MIN_DP = 36f;
    private static final float AVATAR_MAX_DP = 72f;
    private static final float AVATAR_MAX_ASPECT_DIFF_DP = 4f;
    private static final float BADGE_DIAMETER_DP = 16f;
    private static final float BADGE_COMPACT_DIAMETER_DP = 14.5f;
    private static final float BADGE_COMPACT_THRESHOLD_DP = 44f;
    private static final float BADGE_RING_STROKE_DP = 1.5f;

    private static final long SESSION_MS = Long.MAX_VALUE;
    private static final long[] CHECK_INTERVALS_MS = {0L, SESSION_MS};
    public static final int CHECK_INTERVAL_IMMEDIATE_INDEX = 0;
    public static final int CHECK_INTERVAL_ON_LAUNCH_INDEX = 1;
    public static final int DEFAULT_CHECK_INTERVAL_INDEX = CHECK_INTERVAL_IMMEDIATE_INDEX;

    private static volatile boolean initialized = false;
    private static final ThreadLocal<Boolean> IN_AVATAR_CONTAINER_DRAW = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IN_PROFILE_APPLY = new ThreadLocal<>();

    private static final Map<View, WeakReference<Object>> AVATAR_CONTAINER_TO_CHAT =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Class<?>> HOOKED_AVATAR_CONTAINER_CLASSES =
            Collections.synchronizedSet(new HashSet<>());
    private static volatile Field cachedChatCurrentUserField;
    private static volatile Method cachedChatGetCurrentUserMethod;
    private static volatile Field cachedChatArgumentsField;
    private static volatile boolean chatUserLookupScanned = false;
    private static volatile Class<?> cachedSimpleTextViewClass;

    private static final ConcurrentHashMap<Class<?>, UserFieldSet> USER_FIELDS_CACHE =
            new ConcurrentHashMap<>();
    private static final Map<Object, CachedMutualState> MUTUAL_STATE_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<UserCacheKey, CachedMutualState> MUTUAL_STATE_BY_USER =
            new HashMap<>();

    private static volatile boolean imageReceiverScanned = false;
    private static volatile Field imgXField;
    private static volatile Field imgYField;
    private static volatile Field imgWField;
    private static volatile Field imgHField;
    private static volatile Method imgGetXMethod;
    private static volatile Method imgGetYMethod;
    private static volatile Method imgGetWMethod;
    private static volatile Method imgGetHMethod;

    private static volatile boolean avatarRectScanned = false;
    private static volatile Class<?> avatarRectClass;
    private static volatile Field avatarRectField;

    private static volatile boolean getUserScanned = false;
    private static volatile Method getUserBoxedMethod;
    private static volatile Method getUserPrimitiveMethod;

    private static volatile Class<?> cachedUserClass;
    private static volatile Class<?> userIdClass;
    private static volatile boolean userIdScanned = false;
    private static volatile Field userIdField;

    private static final class BadgePaints {
        static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG);
        static final Paint RING = new Paint(Paint.ANTI_ALIAS_FLAG);
        static final Paint ICON = new Paint(Paint.ANTI_ALIAS_FLAG);
        static final Path PATH = new Path();

        static {
            FILL.setStyle(Paint.Style.FILL);
            FILL.setColor(BADGE_BLUE);

            RING.setStyle(Paint.Style.STROKE);

            ICON.setStyle(Paint.Style.STROKE);
            ICON.setColor(Color.WHITE);
            ICON.setStrokeCap(Paint.Cap.ROUND);
            ICON.setStrokeJoin(Paint.Join.ROUND);
        }
    }

    private static final class UserFieldSet {
        final Field mutualContact;
        final Field self;
        final Field bot;
        final Field deleted;
        final Field support;

        UserFieldSet(Field mutualContact, Field self, Field bot, Field deleted, Field support) {
            this.mutualContact = mutualContact;
            this.self = self;
            this.bot = bot;
            this.deleted = deleted;
            this.support = support;
        }
    }

    private static final class CachedMutualState {
        final boolean mutual;
        final long checkedAtMs;

        CachedMutualState(boolean mutual, long checkedAtMs) {
            this.mutual = mutual;
            this.checkedAtMs = checkedAtMs;
        }
    }

    private static final class UserCacheKey {
        final int account;
        final long userId;

        UserCacheKey(int account, long userId) {
            this.account = account;
            this.userId = userId;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof UserCacheKey)) return false;
            UserCacheKey other = (UserCacheKey) obj;
            return account == other.account && userId == other.userId;
        }

        @Override
        public int hashCode() {
            int result = account;
            result = 31 * result + (int) (userId ^ (userId >>> 32));
            return result;
        }
    }

    public static void init() {
        if (initialized) {
            if (!isEnabled()) clearCache();
            return;
        }
        initialized = true;
        try {
            hookAvatarStoryDraw();
            hookChatActivity();
            hookProfileActivity();
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isEnabled() {
        return ConfigManager.showMutualContactBadge != null
                && ConfigManager.showMutualContactBadge.isEnable();
    }

    private static void hookAvatarStoryDraw() {
        Class<?> suClass = ClassLoad.getClass(ClassNames.STORIES_UTILITIES, Utils.classLoader, false);
        Class<?> paramsClass = ClassLoad.getClass(ClassNames.AVATAR_STORY_PARAMS, Utils.classLoader, false);
        if (suClass == null) return;

        final String isDscField = Obfuscate.getFieldName("AvatarStoryParams", "isDialogStoriesCell");
        final boolean hasIsDsc = paramsClass != null
                && ReflectHelper.findFieldIfExists(paramsClass, isDscField) != null;

        String drawMethod = Obfuscate.getMethodName("StoriesUtilities", "drawAvatarWithStory");
        for (Method m : suClass.getDeclaredMethods()) {
            if (!m.getName().equals(drawMethod) || !Modifier.isStatic(m.getModifiers())
                    || m.getReturnType() != void.class || m.getParameterCount() < 5) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p[0] == long.class && p[1] == Canvas.class && !p[2].isPrimitive()
                    && p[3] == boolean.class && (paramsClass == null ? !p[4].isPrimitive() : p[4] == paramsClass)) {
                HMethod.hookMethod(m, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (!isEnabled() || Boolean.TRUE.equals(IN_AVATAR_CONTAINER_DRAW.get())) return;
                        if (isDialogStoriesCell(param.args[4], hasIsDsc, isDscField)) return;
                        long dialogId = param.args[0] instanceof Long ? (Long) param.args[0] : 0L;
                        if (dialogId == 0L) {
                            Long orig = DisableStories.ORIGINAL_AVATAR_DIALOG_ID.get();
                            if (orig != null) dialogId = orig;
                        }
                        if (dialogId <= 0L) return;

                        Canvas canvas = (Canvas) param.args[1];
                        Object imageReceiver = param.args[2];
                        if (canvas == null || imageReceiver == null) return;

                        Object user = getUserById(dialogId);
                        if (!isMutualContactCached(user)) return;

                        float density = resolveDensity(null);
                        ensureImageReceiverReflection(imageReceiver);
                        float x = readFloat(imageReceiver, imgXField, imgGetXMethod);
                        float y = readFloat(imageReceiver, imgYField, imgGetYMethod);
                        float w = readFloat(imageReceiver, imgWField, imgGetWMethod);
                        float h = readFloat(imageReceiver, imgHField, imgGetHMethod);
                        RectF originalAvatarRect = readOriginalAvatarRect(param.args[4]);
                        if (w <= 0f || h <= 0f) {
                            if (originalAvatarRect == null) return;
                            x = originalAvatarRect.left;
                            y = originalAvatarRect.top;
                            w = originalAvatarRect.width();
                            h = originalAvatarRect.height();
                        }
                        if (!isEligibleAvatarSize(w, h, density)
                                && (originalAvatarRect == null
                                || !isEligibleAvatarSize(originalAvatarRect.width(),
                                originalAvatarRect.height(), density))) {
                            return;
                        }

                        boolean avatarOnRight = (x + w * 0.5f) > (canvas.getWidth() * 0.5f);
                        drawCornerBadge(canvas, x, y, w, density, avatarOnRight);
                    }
                });
            }
        }
    }

    private static void hookChatActivity() {
        Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
        if (chatCls == null) return;

        String createViewName = Obfuscate.getMethodName("ChatActivity", "createView");
        Method createViewMethod = ReflectHelper.findMethodInHierarchy(chatCls, createViewName, Context.class);
        if (createViewMethod == null && !"createView".equals(createViewName)) {
            createViewMethod = ReflectHelper.findMethodInHierarchy(chatCls, "createView", Context.class);
        }
        if (createViewMethod == null) return;

        HMethod.hookMethod(createViewMethod, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (param.thisObject == null) return;
                try {
                    Object actionBar = new ChatActivity(param.thisObject).getActionBar();
                    if (!(actionBar instanceof ViewGroup)) return;
                    ViewGroup container = findChatAvatarContainer((ViewGroup) actionBar, 0);
                    if (container == null) return;

                    AVATAR_CONTAINER_TO_CHAT.put(container, new WeakReference<>(param.thisObject));
                    hookAvatarContainerDraw(container.getClass());
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        });
    }

    private static void hookAvatarContainerDraw(Class<?> containerCls) {
        if (containerCls == null || !HOOKED_AVATAR_CONTAINER_CLASSES.add(containerCls)) return;
        Method dispatchDraw = ReflectHelper.findMethodInHierarchy(containerCls, "dispatchDraw", Canvas.class);
        if (dispatchDraw == null) {
            HOOKED_AVATAR_CONTAINER_CLASSES.remove(containerCls);
            return;
        }

        HMethod.hookMethod(dispatchDraw, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (isEnabled()) {
                    IN_AVATAR_CONTAINER_DRAW.set(Boolean.TRUE);
                }
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                IN_AVATAR_CONTAINER_DRAW.remove();
                if (!isEnabled()) return;
                if (!(param.thisObject instanceof ViewGroup) || param.args == null
                        || !(param.args[0] instanceof Canvas)) {
                    return;
                }
                ViewGroup container = (ViewGroup) param.thisObject;
                WeakReference<Object> chatRef = AVATAR_CONTAINER_TO_CHAT.get(container);
                Object chatActivity = chatRef != null ? chatRef.get() : null;
                if (chatActivity == null) return;

                Object user = resolveChatActivityUser(chatActivity);
                if (!isMutualContactCached(user)) return;

                drawBadgeOnChildAvatar((Canvas) param.args[0], container);
            }
        });
    }

    private static void drawBadgeOnChildAvatar(Canvas canvas, ViewGroup container) {
        float density = resolveDensity(container);
        boolean isRtl = container.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        View avatarView = findAvatarChildView(container, density, isRtl);
        if (avatarView == null) return;

        drawCornerBadge(
                canvas,
                avatarView.getLeft(),
                avatarView.getTop(),
                avatarView.getWidth(),
                density,
                isRtl
        );
    }

    private static ViewGroup findChatAvatarContainer(ViewGroup root, int depth) {
        if (root == null || depth > 2) return null;
        int count = root.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = root.getChildAt(i);
            if (!(child instanceof ViewGroup)) continue;
            ViewGroup vg = (ViewGroup) child;
            if (vg.getClass().getName().contains("ChatAvatarContainer")) {
                return vg;
            }
            if (vg instanceof FrameLayout && hasSimpleTextViewChild(vg)) {
                return vg;
            }
        }
        for (int i = 0; i < count; i++) {
            View child = root.getChildAt(i);
            if (child instanceof ViewGroup) {
                ViewGroup found = findChatAvatarContainer((ViewGroup) child, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean hasSimpleTextViewChild(ViewGroup vg) {
        Class<?> stvCls = cachedSimpleTextViewClass;
        if (stvCls == null) {
            stvCls = ClassLoad.getClass("org.telegram.ui.ActionBar.SimpleTextView", Utils.classLoader, false);
            cachedSimpleTextViewClass = stvCls;
        }
        int count = vg.getChildCount();
        for (int i = 0; i < count; i++) {
            View c = vg.getChildAt(i);
            if (c == null) continue;
            if ((stvCls != null && stvCls.isInstance(c)) || c.getClass().getName().contains("SimpleTextView")) {
                return true;
            }
        }
        return false;
    }

    private static Object resolveChatActivityUser(Object chatActivity) {
        if (chatActivity == null) return null;
        ensureChatUserLookup(chatActivity.getClass());
        try {
            if (cachedChatCurrentUserField != null) {
                Object u = cachedChatCurrentUserField.get(chatActivity);
                if (isUserInstance(u)) return u;
            }
            if (cachedChatGetCurrentUserMethod != null) {
                Object u = cachedChatGetCurrentUserMethod.invoke(chatActivity);
                if (isUserInstance(u)) return u;
            }
            if (cachedChatArgumentsField != null) {
                Object rawBundle = cachedChatArgumentsField.get(chatActivity);
                if (rawBundle instanceof Bundle) {
                    Bundle args = (Bundle) rawBundle;
                    long userId = args.getLong("user_id", 0L);
                    long chatId = args.getLong("chat_id", 0L);
                    if (userId > 0L && chatId == 0L) {
                        return getUserById(userId);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void ensureChatUserLookup(Class<?> chatCls) {
        if (chatUserLookupScanned || chatCls == null) return;
        synchronized (MutualContactBadge.class) {
            if (chatUserLookupScanned) return;
            Class<?> userCls = cachedUserClass;
            if (userCls == null) {
                userCls = ClassLoad.getClass(ClassNames.TLRPC_USER, Utils.classLoader, false);
                cachedUserClass = userCls;
            }

            Field namedUser = ReflectHelper.findFieldIfExists(chatCls, "currentUser");
            if (namedUser != null && userCls != null && userCls.isAssignableFrom(namedUser.getType())) {
                namedUser.setAccessible(true);
                cachedChatCurrentUserField = namedUser;
            }

            Method getCurrentUser = ReflectHelper.findMethodInHierarchy(chatCls, "getCurrentUser");
            if (getCurrentUser != null && getCurrentUser.getParameterCount() == 0
                    && userCls != null && userCls.isAssignableFrom(getCurrentUser.getReturnType())) {
                getCurrentUser.setAccessible(true);
                cachedChatGetCurrentUserMethod = getCurrentUser;
            } else if (userCls != null) {
                Method uniqueMethod = null;
                int matches = 0;
                for (Method m : chatCls.getDeclaredMethods()) {
                    if (!Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 0
                            && userCls.isAssignableFrom(m.getReturnType())) {
                        uniqueMethod = m;
                        matches++;
                    }
                }
                if (matches == 1 && uniqueMethod != null) {
                    uniqueMethod.setAccessible(true);
                    cachedChatGetCurrentUserMethod = uniqueMethod;
                }
            }

            for (Class<?> c = chatCls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && Bundle.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        cachedChatArgumentsField = f;
                        break;
                    }
                }
                if (cachedChatArgumentsField != null) break;
            }
            chatUserLookupScanned = true;
        }
    }

    private static void hookProfileActivity() {
        Class<?> profileCls = ClassLoad.getClass(ClassNames.PROFILE_ACTIVITY, Utils.classLoader, false);
        if (profileCls == null) return;

        HMethod.hookMethod(profileCls,
                Obfuscate.getMethodName("ProfileActivity", "updateProfileData"),
                ArgsResolver.merge("updateProfileData", new Class[]{boolean.class},
                        new BaseMethodHook() {
                            @Override
                            protected void afterMethod(MethodHookParam param) {
                                applyToProfile(param.thisObject);
                            }
                        })
        );

        String updateOnline = Obfuscate.getMethodName("ProfileActivity", "updateOnlineTextView");
        if (ReflectHelper.findMethodExactIfExists(profileCls, updateOnline) != null) {
            HMethod.hookMethod(profileCls, updateOnline, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    applyToProfile(param.thisObject);
                }
            });
        } else if (ReflectHelper.findMethodExactIfExists(profileCls, updateOnline, boolean.class) != null) {
            HMethod.hookMethod(profileCls, updateOnline, boolean.class, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    applyToProfile(param.thisObject);
                }
            });
        }
    }

    private static void applyToProfile(Object profileObj) {
        if (profileObj == null || Boolean.TRUE.equals(IN_PROFILE_APPLY.get())) return;
        IN_PROFILE_APPLY.set(Boolean.TRUE);
        try {
            ProfileActivity pa = new ProfileActivity(profileObj);
            Object[] onlineViews = pa.getOnlineTextView();
            if (onlineViews == null || onlineViews.length == 0) return;

            long userId = pa.getUserId();
            boolean show = false;
            if (isEnabled() && userId > 0L) {
                Object user = getUserById(userId);
                show = isMutualContactCached(user);
            }

            String label = null;
            float density = 0f;
            for (int i = 0; i < onlineViews.length; i++) {
                Object rawView = onlineViews[i];
                if (rawView == null) continue;
                SimpleTextView stv = new SimpleTextView(rawView);
                View v = stv.getSimpleTextView();
                if (v == null) continue;

                CharSequence current = stv.getText();
                if (show) {
                    if (TextUtils.isEmpty(current) || hasMutualPillSpan(current)) continue;
                    if (density <= 0f) density = resolveDensity(v);
                    boolean compact = (i == 0 && onlineViews.length > 1);
                    if (!compact && label == null) {
                        label = Translator.get(Keys.MutualContactShort);
                    }
                    SpannableStringBuilder ssb = new SpannableStringBuilder(current);
                    int spanStart = ssb.length();
                    ssb.append(" \u200B");
                    ssb.setSpan(new MutualContactPillSpan(density, compact, label),
                            spanStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    stv.setText(ssb, true);
                } else {
                    CharSequence stripped = stripMutualPillSpan(current);
                    if (stripped != null) {
                        stv.setText(stripped, true);
                    }
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            IN_PROFILE_APPLY.remove();
        }
    }

    private static boolean hasMutualPillSpan(CharSequence text) {
        if (!(text instanceof Spanned)) return false;
        MutualContactPillSpan[] spans = ((Spanned) text).getSpans(0, text.length(), MutualContactPillSpan.class);
        return spans != null && spans.length > 0;
    }

    private static CharSequence stripMutualPillSpan(CharSequence text) {
        if (!(text instanceof Spanned)) return null;
        MutualContactPillSpan[] spans = ((Spanned) text).getSpans(0, text.length(), MutualContactPillSpan.class);
        if (spans == null || spans.length == 0) return null;
        SpannableStringBuilder ssb = new SpannableStringBuilder(text);
        for (int i = spans.length - 1; i >= 0; i--) {
            int s = ssb.getSpanStart(spans[i]);
            int e = ssb.getSpanEnd(spans[i]);
            ssb.removeSpan(spans[i]);
            if (s >= 0 && e > s) {
                ssb.delete(s, e);
            }
        }
        return ssb;
    }

    static float computeBadgeDiameterDp(float avatarWidthDp) {
        return avatarWidthDp <= BADGE_COMPACT_THRESHOLD_DP ? BADGE_COMPACT_DIAMETER_DP : BADGE_DIAMETER_DP;
    }

    private static void drawCornerBadge(Canvas canvas, float avatarX, float avatarY, float avatarW,
                                        float density, boolean avatarOnRight) {
        float avatarWidthDp = density > 0f ? (avatarW / density) : 50f;
        float diameter = computeBadgeDiameterDp(avatarWidthDp) * density;
        float radius = diameter * 0.5f;
        float cx = computeBadgeCenterX(avatarX, avatarW, radius, canvas.getWidth(), avatarOnRight);
        float cy = computeBadgeCenterY(avatarY, radius, canvas.getHeight());

        float ringStroke = BADGE_RING_STROKE_DP * density;
        BadgePaints.RING.setStrokeWidth(ringStroke);
        BadgePaints.RING.setColor(Theme.isLight() ? RING_LIGHT : RING_DARK);

        canvas.drawCircle(cx, cy, radius, BadgePaints.FILL);
        canvas.drawCircle(cx, cy, radius - ringStroke * 0.5f, BadgePaints.RING);
        drawMutualArrows(canvas, cx, cy, radius * 0.54f, 1.35f * density, Color.WHITE);
    }

    private static void drawMutualArrows(Canvas canvas, float cx, float cy, float halfSpan,
                                         float strokeWidth, int color) {
        BadgePaints.ICON.setColor(color);
        BadgePaints.ICON.setStrokeWidth(strokeWidth);

        float rowOffset = halfSpan * 0.48f;
        float tip = halfSpan * 0.52f;
        float left = cx - halfSpan;
        float right = cx + halfSpan;
        float topY = cy - rowOffset;
        float botY = cy + rowOffset;

        BadgePaints.PATH.reset();
        // Top arrow pointing right (->)
        BadgePaints.PATH.moveTo(left, topY);
        BadgePaints.PATH.lineTo(right, topY);
        BadgePaints.PATH.moveTo(right - tip, topY - tip);
        BadgePaints.PATH.lineTo(right, topY);
        BadgePaints.PATH.lineTo(right - tip, topY + tip);

        // Bottom arrow pointing left (<-)
        BadgePaints.PATH.moveTo(right, botY);
        BadgePaints.PATH.lineTo(left, botY);
        BadgePaints.PATH.moveTo(left + tip, botY - tip);
        BadgePaints.PATH.lineTo(left, botY);
        BadgePaints.PATH.lineTo(left + tip, botY + tip);

        canvas.drawPath(BadgePaints.PATH, BadgePaints.ICON);
    }

    static boolean isMutualContact(Object user) {
        if (user == null) return false;
        UserFieldSet fs = getUserFields(user.getClass());
        if (fs.mutualContact == null) return false;
        try {
            if (!fs.mutualContact.getBoolean(user)) return false;
            if (fs.self != null && fs.self.getBoolean(user)) return false;
            if (fs.bot != null && fs.bot.getBoolean(user)) return false;
            if (fs.deleted != null && fs.deleted.getBoolean(user)) return false;
            if (fs.support != null && fs.support.getBoolean(user)) return false;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static long resolveIntervalMs(int index) {
        if (index != CHECK_INTERVAL_IMMEDIATE_INDEX && index != CHECK_INTERVAL_ON_LAUNCH_INDEX) {
            index = DEFAULT_CHECK_INTERVAL_INDEX;
        }
        return CHECK_INTERVALS_MS[index];
    }

    static boolean isCacheFresh(long checkedAtMs, long nowMs, long intervalMs) {
        if (intervalMs <= 0L) return false;
        long ageMs = nowMs - checkedAtMs;
        return ageMs >= 0L && ageMs < intervalMs;
    }

    private static boolean isMutualContactCached(Object user) {
        int index = ConfigManager.mutualContactCheckInterval != null
                ? ConfigManager.mutualContactCheckInterval.getIntValue()
                : DEFAULT_CHECK_INTERVAL_INDEX;
        return isMutualContactCached(user, resolveIntervalMs(index),
                System.nanoTime() / 1_000_000L);
    }

    static boolean isMutualContactCached(Object user, long intervalMs, long nowMs) {
        return isMutualContactCached(user, intervalMs, nowMs, getSelectedAccountSafe());
    }

    static boolean isMutualContactCached(Object user, long intervalMs, long nowMs, int account) {
        if (user == null) return false;
        if (intervalMs <= 0L) return isMutualContact(user);

        long userId = getUserId(user);
        if (userId != 0L) {
            UserCacheKey key = new UserCacheKey(account, userId);
            synchronized (MUTUAL_STATE_BY_USER) {
                CachedMutualState cached = MUTUAL_STATE_BY_USER.get(key);
                if (cached != null && isCacheFresh(cached.checkedAtMs, nowMs, intervalMs)) {
                    return cached.mutual;
                }
                boolean mutual = isMutualContact(user);
                MUTUAL_STATE_BY_USER.put(key, new CachedMutualState(mutual, nowMs));
                return mutual;
            }
        }

        synchronized (MUTUAL_STATE_CACHE) {
            CachedMutualState cached = MUTUAL_STATE_CACHE.get(user);
            if (cached != null && isCacheFresh(cached.checkedAtMs, nowMs, intervalMs)) {
                return cached.mutual;
            }
            boolean mutual = isMutualContact(user);
            MUTUAL_STATE_CACHE.put(user, new CachedMutualState(mutual, nowMs));
            return mutual;
        }
    }

    static void clearCache() {
        synchronized (MUTUAL_STATE_CACHE) {
            MUTUAL_STATE_CACHE.clear();
        }
        synchronized (MUTUAL_STATE_BY_USER) {
            MUTUAL_STATE_BY_USER.clear();
        }
    }

    public static void onCheckIntervalChanged() {
        clearCache();
    }

    private static UserFieldSet getUserFields(Class<?> cls) {
        UserFieldSet cached = USER_FIELDS_CACHE.get(cls);
        if (cached != null) return cached;
        UserFieldSet created = new UserFieldSet(
                findBoolField(cls, "mutual_contact"),
                findBoolField(cls, "self"),
                findBoolField(cls, "bot"),
                findBoolField(cls, "deleted"),
                findBoolField(cls, "support")
        );
        USER_FIELDS_CACHE.putIfAbsent(cls, created);
        return created;
    }

    private static Field findBoolField(Class<?> cls, String key) {
        String mapped = Obfuscate.getFieldName("TLRPC$User", key);
        Field f = ReflectHelper.findFieldIfExists(cls, mapped);
        if (f == null && !key.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, key);
        }
        if (f != null && f.getType() == boolean.class) {
            f.setAccessible(true);
            return f;
        }
        return null;
    }

    static boolean isEligibleAvatarSize(float width, float height, float density) {
        if (density <= 0f) return false;
        float wDp = width / density;
        float hDp = height / density;
        return wDp >= AVATAR_MIN_DP && wDp <= AVATAR_MAX_DP
                && Math.abs(wDp - hDp) <= AVATAR_MAX_ASPECT_DIFF_DP;
    }

    static float computeBadgeCenterX(float avatarX, float avatarW, float badgeRadius,
                                     float canvasW, boolean avatarOnRight) {
        float cx = avatarOnRight
                ? (avatarX + badgeRadius)
                : (avatarX + avatarW - badgeRadius);
        float minX = badgeRadius + 1f;
        float maxX = Math.max(minX, canvasW - badgeRadius - 1f);
        return Math.max(minX, Math.min(cx, maxX));
    }

    static float computeBadgeCenterY(float avatarY, float badgeRadius, float canvasH) {
        float cy = avatarY + badgeRadius;
        float minY = badgeRadius + 1f;
        float maxY = Math.max(minY, canvasH - badgeRadius - 1f);
        return Math.max(minY, Math.min(cy, maxY));
    }

    private static View findAvatarChildView(ViewGroup cell, float density, boolean preferRightmost) {
        View best = null;
        int bestEdge = preferRightmost ? Integer.MIN_VALUE : Integer.MAX_VALUE;
        int count = cell.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = cell.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE) continue;
            if (!isEligibleAvatarSize(child.getWidth(), child.getHeight(), density)) continue;
            int edge = child.getLeft();
            if (best == null || (preferRightmost ? edge > bestEdge : edge < bestEdge)) {
                best = child;
                bestEdge = edge;
            }
        }
        return best;
    }

    private static boolean isUserInstance(Object obj) {
        if (obj == null) return false;
        Class<?> uc = cachedUserClass;
        if (uc == null) {
            uc = ClassLoad.getClass(ClassNames.TLRPC_USER, Utils.classLoader, false);
            cachedUserClass = uc;
        }
        return uc != null && uc.isInstance(obj);
    }

    private static long getUserId(Object user) {
        if (user == null) return 0L;
        Class<?> cls = user.getClass();
        if (!userIdScanned || userIdClass != cls) {
            synchronized (MutualContactBadge.class) {
                if (!userIdScanned || userIdClass != cls) {
                    String mapped = Obfuscate.getFieldName("TLRPC$User", "id");
                    Field found = ReflectHelper.findFieldIfExists(cls, mapped);
                    if (found == null && !"id".equals(mapped)) {
                        found = ReflectHelper.findFieldIfExists(cls, "id");
                    }
                    if (found != null && found.getType() == long.class) {
                        found.setAccessible(true);
                        userIdField = found;
                    } else {
                        userIdField = null;
                    }
                    userIdClass = cls;
                    userIdScanned = true;
                }
            }
        }
        Field f = userIdField;
        if (f == null) return 0L;
        try {
            return f.getLong(user);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static int getSelectedAccountSafe() {
        try {
            return UserConfig.getSelectedAccount();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static Object getUserById(long userId) {
        try {
            MessagesController mcWrapper = MessagesController.getMessagesController();
            Object mc = mcWrapper != null ? mcWrapper.getMessagesControllerObject() : null;
            if (mc == null) return null;

            if (!getUserScanned) {
                synchronized (MutualContactBadge.class) {
                    if (!getUserScanned) {
                        String name = Obfuscate.getMethodName("MessagesController", "getUser");
                        getUserBoxedMethod = ReflectHelper.findMethodExactIfExists(mc.getClass(), name, Long.class);
                        if (getUserBoxedMethod == null && !"getUser".equals(name)) {
                            getUserBoxedMethod = ReflectHelper.findMethodExactIfExists(mc.getClass(), "getUser", Long.class);
                        }
                        getUserPrimitiveMethod = ReflectHelper.findMethodExactIfExists(mc.getClass(), name, long.class);
                        if (getUserPrimitiveMethod == null && !"getUser".equals(name)) {
                            getUserPrimitiveMethod = ReflectHelper.findMethodExactIfExists(mc.getClass(), "getUser", long.class);
                        }
                        getUserScanned = true;
                    }
                }
            }
            if (getUserBoxedMethod != null) {
                return getUserBoxedMethod.invoke(mc, Long.valueOf(userId));
            }
            if (getUserPrimitiveMethod != null) {
                return getUserPrimitiveMethod.invoke(mc, userId);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isDialogStoriesCell(Object params, boolean hasIsDsc, String isDscField) {
        if (!hasIsDsc || params == null) return false;
        try {
            return ReflectHelper.getBooleanField(params, isDscField);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureImageReceiverReflection(Object ir) {
        if (imageReceiverScanned || ir == null) return;
        synchronized (MutualContactBadge.class) {
            if (imageReceiverScanned) return;
            Class<?> irCls = ir.getClass();
            imgXField = findFieldWithFallback(irCls, "ImageReceiver", "imageX", "imageX");
            imgYField = findFieldWithFallback(irCls, "ImageReceiver", "imageY", "imageY");
            imgWField = findFieldWithFallback(irCls, "ImageReceiver", "imageW", "imageW");
            imgHField = findFieldWithFallback(irCls, "ImageReceiver", "imageH", "imageH");

            imgGetXMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageX");
            imgGetYMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageY");
            imgGetWMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageWidth");
            imgGetHMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageHeight");
            imageReceiverScanned = true;
        }
    }

    private static RectF readOriginalAvatarRect(Object params) {
        if (params == null) return null;
        ensureAvatarRectReflection(params.getClass());
        Field f = avatarRectField;
        if (f == null) return null;
        try {
            Object value = f.get(params);
            if (!(value instanceof RectF)) return null;
            RectF rect = (RectF) value;
            if (rect.width() <= 0f || rect.height() <= 0f) return null;
            return rect;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void ensureAvatarRectReflection(Class<?> cls) {
        if (avatarRectScanned && avatarRectClass == cls) return;
        synchronized (MutualContactBadge.class) {
            if (avatarRectScanned && avatarRectClass == cls) return;
            Field found = ReflectHelper.findFieldIfExists(cls, "originalAvatarRect");
            if (found == null || found.getType() != RectF.class
                    || Modifier.isStatic(found.getModifiers())) {
                found = null;
                for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
                    for (Field f : c.getDeclaredFields()) {
                        if (!Modifier.isStatic(f.getModifiers()) && f.getType() == RectF.class) {
                            found = f;
                            break;
                        }
                    }
                    if (found != null) break;
                }
            }
            if (found != null) found.setAccessible(true);
            avatarRectField = found;
            avatarRectClass = cls;
            avatarRectScanned = true;
        }
    }

    private static Field findFieldWithFallback(Class<?> cls, String mapClass, String mapKey, String fallbackName) {
        if (cls == null) return null;
        String mapped = Obfuscate.getFieldName(mapClass, mapKey);
        Field f = ReflectHelper.findFieldIfExists(cls, mapped);
        if (f == null && fallbackName != null && !fallbackName.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, fallbackName);
        }
        return f;
    }

    private static float readFloat(Object target, Field field, Method getter) {
        try {
            if (field != null) return field.getFloat(target);
            if (getter != null) {
                Object res = getter.invoke(target);
                if (res instanceof Float) return (Float) res;
            }
        } catch (Throwable ignored) {
        }
        return 0f;
    }

    private static float resolveDensity(View v) {
        if (v != null && v.getResources() != null) {
            float d = v.getResources().getDisplayMetrics().density;
            if (d > 0f) return d;
        }
        Context ctx = ApplicationLoaderHook.getApplicationContext();
        if (ctx != null && ctx.getResources() != null) {
            float d = ctx.getResources().getDisplayMetrics().density;
            if (d > 0f) return d;
        }
        float d = Resources.getSystem().getDisplayMetrics().density;
        return d > 0f ? d : 3f;
    }

    private static final class MutualContactPillSpan extends ReplacementSpan {

        private final float density;
        private final boolean compact;
        private final String label;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        MutualContactPillSpan(float density, boolean compact, String label) {
            this.density = density;
            this.compact = compact;
            this.label = label;
            this.bgPaint.setStyle(Paint.Style.FILL);
            this.bgPaint.setColor(BADGE_BLUE);
            this.borderPaint.setStyle(Paint.Style.STROKE);
            this.borderPaint.setColor(PILL_BORDER_COLOR);
            this.borderPaint.setStrokeWidth(Math.max(1f, 0.85f * density));
        }

        private float measureLabel(Paint basePaint) {
            if (compact || label == null || label.isEmpty()) return 0f;
            labelPaint.set(basePaint);
            labelPaint.setTextSize(basePaint.getTextSize() * 0.80f);
            labelPaint.setFakeBoldText(true);
            return labelPaint.measureText(label);
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            float marginStart = 4.5f * density;
            float padH = 5.5f * density;
            float iconSize = 10.5f * density;
            float labelW = measureLabel(paint);
            float textGap = labelW > 0f ? 3.5f * density : 0f;
            return Math.round(marginStart + padH * 2f + iconSize + textGap + labelW);
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int y, int bottom, Paint paint) {
            float marginStart = 4.5f * density;
            float padH = 5.5f * density;
            float iconSize = 10.5f * density;
            float labelW = measureLabel(paint);
            float textGap = labelW > 0f ? 3.5f * density : 0f;
            float pillW = padH * 2f + iconSize + textGap + labelW;
            float pillH = Math.max(15f * density, paint.getTextSize() * 1.18f);

            Paint.FontMetrics fm = paint.getFontMetrics();
            float textCenterY = y + (fm.ascent + fm.descent) * 0.5f;
            float left = x + marginStart;
            float rectTop = textCenterY - pillH * 0.5f;
            float rectBottom = textCenterY + pillH * 0.5f;
            float radius = pillH * 0.5f;

            canvas.drawRoundRect(left, rectTop, left + pillW, rectBottom, radius, radius, bgPaint);
            canvas.drawRoundRect(left, rectTop, left + pillW, rectBottom, radius, radius, borderPaint);

            float iconCx = left + padH + iconSize * 0.5f;
            drawMutualArrows(canvas, iconCx, textCenterY, iconSize * 0.44f, 1.25f * density, Color.WHITE);

            if (labelW > 0f) {
                labelPaint.setColor(Color.WHITE);
                Paint.FontMetrics lfm = labelPaint.getFontMetrics();
                float labelBaseline = textCenterY - (lfm.ascent + lfm.descent) * 0.5f;
                canvas.drawText(label, left + padH + iconSize + textGap, labelBaseline, labelPaint);
            }
        }
    }
}
