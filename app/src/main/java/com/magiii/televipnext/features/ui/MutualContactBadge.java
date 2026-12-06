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
import android.view.ViewParent;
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
import com.magiii.televipnext.virtuals.ui.ChatActivity;
import com.magiii.televipnext.virtuals.ui.ProfileActivity;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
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
    private static final float MIN_VISIBLE_ALPHA = 0.02f;
    private static final long THEME_CACHE_TTL_MS = 250L;
    private static final String EXTRA_ORIG_DIALOG_ID = "televip_mutual_orig_dialog_id";

    private static volatile boolean initialized = false;
    private static final ThreadLocal<Integer> STORY_DRAW_DEPTH = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IN_PROFILE_APPLY = new ThreadLocal<>();

    private static final Map<View, WeakReference<Object>> AVATAR_CONTAINER_TO_CHAT =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Method> HOOKED_DRAW_METHODS =
            Collections.synchronizedSet(new HashSet<>());
    private static volatile Field cachedChatCurrentUserField;
    private static volatile Method cachedChatGetCurrentUserMethod;
    private static volatile Field cachedChatArgumentsField;
    private static volatile boolean chatUserLookupScanned = false;
    private static volatile Class<?> cachedSimpleTextViewClass;

    private static final ConcurrentHashMap<Class<?>, UserFieldSet> USER_FIELDS_CACHE =
            new ConcurrentHashMap<>();

    private static volatile boolean imageReceiverScanned = false;
    private static volatile Field imgXField;
    private static volatile Field imgYField;
    private static volatile Field imgWField;
    private static volatile Field imgHField;
    private static volatile Field imgParentViewField;
    private static volatile Field imgVisibleField;
    private static volatile Field imgAlphaField;
    private static volatile Method imgGetXMethod;
    private static volatile Method imgGetYMethod;
    private static volatile Method imgGetWMethod;
    private static volatile Method imgGetHMethod;
    private static volatile Method imgGetParentViewMethod;
    private static volatile Method imgGetVisibleMethod;
    private static volatile Method imgGetAlphaMethod;

    private static volatile boolean paramsReflectionScanned = false;
    private static volatile Field paramsOrigRectField;
    private static volatile Field paramsAlphaField;

    private static volatile boolean getUserScanned = false;
    private static volatile Method getUserBoxedMethod;
    private static volatile Method getUserPrimitiveMethod;

    private static volatile Class<?> cachedUserClass;
    private static volatile Class<?> cachedUserCellClass;
    private static volatile Field cachedUserCellObjField;
    private static volatile boolean userCellHookInstalled = false;

    private static volatile long lastThemeCheckMs = 0L;
    private static volatile boolean cachedIsLightTheme = true;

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

    public static void init() {
        if (initialized) return;
        initialized = true;
        try {
            hookAvatarStoryDraw();
            hookUserCell();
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

        if (paramsClass != null) {
            ensureParamsReflection(paramsClass);
        }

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
                    protected void beforeMethod(MethodHookParam param) {
                        Integer prev = STORY_DRAW_DEPTH.get();
                        STORY_DRAW_DEPTH.set((prev != null ? prev : 0) + 1);
                        if (!isEnabled() || param.args == null || param.args.length < 5) return;
                        long argId = param.args[0] instanceof Long ? (Long) param.args[0] : 0L;
                        long origId = resolveOriginalDialogId(argId, null, DisableStories.ORIGINAL_AVATAR_DIALOG_ID.get());
                        if (origId > 0L) {
                            param.setObjectExtra(EXTRA_ORIG_DIALOG_ID, origId);
                        }
                    }

                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        Integer cur = STORY_DRAW_DEPTH.get();
                        int nextDepth = cur != null ? cur - 1 : 0;
                        if (nextDepth <= 0) {
                            STORY_DRAW_DEPTH.remove();
                        } else {
                            STORY_DRAW_DEPTH.set(nextDepth);
                            return;
                        }
                        if (param.hasThrowable() || !isEnabled()) return;
                        if (param.args == null || param.args.length < 5) return;
                        Object paramsObj = param.args[4];
                        if (isDialogStoriesCell(paramsObj, hasIsDsc, isDscField)) return;

                        long argId = param.args[0] instanceof Long ? (Long) param.args[0] : 0L;
                        Object extra = param.getObjectExtra(EXTRA_ORIG_DIALOG_ID);
                        Long extraId = extra instanceof Long ? (Long) extra : null;
                        long dialogId = resolveOriginalDialogId(
                                argId, extraId, DisableStories.ORIGINAL_AVATAR_DIALOG_ID.get());
                        if (dialogId <= 0L) return;

                        Canvas canvas = param.args[1] instanceof Canvas ? (Canvas) param.args[1] : null;
                        Object imageReceiver = param.args[2];
                        if (canvas == null || imageReceiver == null) return;

                        ensureImageReceiverReflection(imageReceiver);
                        View parentView = readImageReceiverParentView(imageReceiver);
                        if (isInsideManagedAvatarContainer(parentView)) return;
                        if (parentView != null && (parentView.getVisibility() != View.VISIBLE
                                || !isAlphaVisible(parentView.getAlpha()))) {
                            return;
                        }
                        if (!isImageReceiverVisible(imageReceiver)) return;

                        Object user = getUserById(dialogId);
                        if (!isMutualContact(user)) return;

                        if (paramsObj != null) {
                            ensureParamsReflection(paramsObj.getClass());
                        }
                        float alpha = combineAlpha(readParamsAlpha(paramsObj), readImageReceiverAlpha(imageReceiver));
                        if (!isAlphaVisible(alpha)) return;

                        RectF origRect = readParamsOriginalRect(paramsObj);
                        float x;
                        float y;
                        float w;
                        float h;
                        if (origRect != null && origRect.width() > 0f && origRect.height() > 0f) {
                            x = origRect.left;
                            y = origRect.top;
                            w = origRect.width();
                            h = origRect.height();
                        } else {
                            x = readFloat(imageReceiver, imgXField, imgGetXMethod);
                            y = readFloat(imageReceiver, imgYField, imgGetYMethod);
                            w = readFloat(imageReceiver, imgWField, imgGetWMethod);
                            h = readFloat(imageReceiver, imgHField, imgGetHMethod);
                        }

                        float density = resolveDensity(parentView);
                        if (!isEligibleAvatarSize(w, h, density)) return;

                        float boundsW = (parentView != null && parentView.getWidth() > 0)
                                ? parentView.getWidth() : canvas.getWidth();
                        float boundsH = (parentView != null && parentView.getHeight() > 0)
                                ? parentView.getHeight() : canvas.getHeight();
                        boolean isParentRtl = parentView != null
                                && parentView.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                        boolean avatarOnRight = resolveAvatarOnRight(x, w, boundsW, isParentRtl);

                        drawCornerBadge(canvas, x, y, w, boundsW, boundsH, density, avatarOnRight, alpha);
                    }
                });
            }
        }
    }

    private static void hookUserCell() {
        Class<?> userCellCls = ClassLoad.getClass(ClassNames.USER_CELL, Utils.classLoader, false);
        if (userCellCls == null) return;

        Field objField = resolveUserCellCurrentObjectField(userCellCls);
        if (objField == null) return;

        Method drawChild = findNonFrameworkMethod(userCellCls, "drawChild", Canvas.class, View.class, long.class);
        if (drawChild != null && HOOKED_DRAW_METHODS.add(drawChild)) {
            cachedUserCellClass = userCellCls;
            cachedUserCellObjField = objField;
            HMethod.hookMethod(drawChild, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (!isEnabled()) return;
                    if (!userCellCls.isInstance(param.thisObject)
                            || !(param.thisObject instanceof ViewGroup)
                            || param.args == null || param.args.length < 2
                            || !(param.args[0] instanceof Canvas)
                            || !(param.args[1] instanceof View)) {
                        return;
                    }
                    ViewGroup cell = (ViewGroup) param.thisObject;
                    View child = (View) param.args[1];
                    float density = resolveDensity(cell);
                    if (!isCandidateAvatarChild(cell, child, density)) return;

                    Object obj = readUserCellCurrentObject(cell);
                    if (!isUserInstance(obj) || !isMutualContact(obj)) return;

                    drawBadgeForAvatarChild((Canvas) param.args[0], cell, child, density);
                }
            });
            userCellHookInstalled = true;
            return;
        }

        Method declaredDispatchDraw = findNonFrameworkMethod(userCellCls, "dispatchDraw", Canvas.class);
        if (declaredDispatchDraw != null && HOOKED_DRAW_METHODS.add(declaredDispatchDraw)) {
            cachedUserCellClass = userCellCls;
            cachedUserCellObjField = objField;
            HMethod.hookMethod(declaredDispatchDraw, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (!isEnabled()) return;
                    if (!userCellCls.isInstance(param.thisObject)
                            || !(param.thisObject instanceof ViewGroup)
                            || param.args == null
                            || !(param.args[0] instanceof Canvas)) {
                        return;
                    }
                    ViewGroup cell = (ViewGroup) param.thisObject;
                    Object obj = readUserCellCurrentObject(cell);
                    if (!isUserInstance(obj) || !isMutualContact(obj)) return;

                    drawBadgeOnChildAvatar((Canvas) param.args[0], cell);
                }
            });
            userCellHookInstalled = true;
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

                    if (hookAvatarContainerDraw(container.getClass())) {
                        AVATAR_CONTAINER_TO_CHAT.put(container, new WeakReference<>(param.thisObject));
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        });
    }

    private static boolean hookAvatarContainerDraw(Class<?> containerCls) {
        if (containerCls == null) return false;

        Method drawChild = findNonFrameworkMethod(containerCls, "drawChild", Canvas.class, View.class, long.class);
        if (drawChild != null) {
            if (HOOKED_DRAW_METHODS.add(drawChild)) {
                HMethod.hookMethod(drawChild, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (!isEnabled()) return;
                        if (!(param.thisObject instanceof ViewGroup)
                                || param.args == null || param.args.length < 2
                                || !(param.args[0] instanceof Canvas)
                                || !(param.args[1] instanceof View)) {
                            return;
                        }
                        ViewGroup container = (ViewGroup) param.thisObject;
                        WeakReference<Object> chatRef = AVATAR_CONTAINER_TO_CHAT.get(container);
                        Object chatActivity = chatRef != null ? chatRef.get() : null;
                        if (chatActivity == null) return;

                        View child = (View) param.args[1];
                        float density = resolveDensity(container);
                        if (!isCandidateAvatarChild(container, child, density)) return;

                        Object user = resolveChatActivityUser(chatActivity);
                        if (!isMutualContact(user)) return;

                        drawBadgeForAvatarChild((Canvas) param.args[0], container, child, density);
                    }
                });
            }
            return true;
        }

        Method dispatchDraw = findNonFrameworkMethod(containerCls, "dispatchDraw", Canvas.class);
        if (dispatchDraw == null) {
            dispatchDraw = ReflectHelper.findMethodInHierarchy(containerCls, "dispatchDraw", Canvas.class);
        }
        if (dispatchDraw == null) return false;

        if (HOOKED_DRAW_METHODS.add(dispatchDraw)) {
            HMethod.hookMethod(dispatchDraw, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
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
                    if (!isMutualContact(user)) return;

                    drawBadgeOnChildAvatar((Canvas) param.args[0], container);
                }
            });
        }
        return true;
    }

    private static boolean isCandidateAvatarChild(ViewGroup container, View child, float density) {
        if (child == null || child.getVisibility() != View.VISIBLE || !isAlphaVisible(child.getAlpha())) {
            return false;
        }
        float[] bounds = computeChildVisualBounds(child);
        if (!isEligibleAvatarSize(bounds[2], bounds[3], density)) return false;
        boolean isRtl = container.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        return findAvatarChildView(container, density, isRtl) == child;
    }

    private static void drawBadgeOnChildAvatar(Canvas canvas, ViewGroup container) {
        float density = resolveDensity(container);
        boolean isRtl = container.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        View avatarView = findAvatarChildView(container, density, isRtl);
        if (avatarView == null) return;

        drawBadgeForAvatarChild(canvas, container, avatarView, density);
    }

    private static void drawBadgeForAvatarChild(Canvas canvas, ViewGroup container, View avatarView, float density) {
        if (avatarView == null || avatarView.getVisibility() != View.VISIBLE) return;
        float alpha = avatarView.getAlpha();
        if (!isAlphaVisible(alpha)) return;

        float[] bounds = computeChildVisualBounds(avatarView);
        if (!isEligibleAvatarSize(bounds[2], bounds[3], density)) return;

        float boundsW = container.getWidth() > 0 ? container.getWidth() : canvas.getWidth();
        float boundsH = container.getHeight() > 0 ? container.getHeight() : canvas.getHeight();
        boolean isRtl = container.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;

        drawCornerBadge(
                canvas,
                bounds[0],
                bounds[1],
                bounds[2],
                boundsW,
                boundsH,
                density,
                isRtl,
                alpha
        );
    }

    private static boolean isInsideManagedAvatarContainer(View parentView) {
        if (parentView == null) return false;
        Class<?> ucCls = (userCellHookInstalled && cachedUserCellObjField != null)
                ? cachedUserCellClass : null;
        ViewParent vp = parentView.getParent();
        for (int depth = 0; depth < 2 && vp != null; depth++, vp = vp.getParent()) {
            if (ucCls != null && ucCls.isInstance(vp)) {
                return true;
            }
            if (vp instanceof View) {
                WeakReference<Object> chatRef = AVATAR_CONTAINER_TO_CHAT.get(vp);
                if (chatRef != null && chatRef.get() != null) {
                    return true;
                }
            }
        }
        return false;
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
        if (!hookProfileOnlineMethod(profileCls, updateOnline)) {
            if (!"updateOnlineText".equals(updateOnline) && hookProfileOnlineMethod(profileCls, "updateOnlineText")) {
                return;
            }
            if (!"updateOnlineTextView".equals(updateOnline)) {
                hookProfileOnlineMethod(profileCls, "updateOnlineTextView");
            }
        }
    }

    private static boolean hookProfileOnlineMethod(Class<?> profileCls, String methodName) {
        if (profileCls == null || methodName == null) return false;
        if (ReflectHelper.findMethodExactIfExists(profileCls, methodName) != null) {
            HMethod.hookMethod(profileCls, methodName, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    applyToProfile(param.thisObject);
                }
            });
            return true;
        }
        if (ReflectHelper.findMethodExactIfExists(profileCls, methodName, boolean.class) != null) {
            HMethod.hookMethod(profileCls, methodName, boolean.class, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    applyToProfile(param.thisObject);
                }
            });
            return true;
        }
        return false;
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
                show = isMutualContact(user);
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

    private static boolean resolveIsLightTheme() {
        long now = System.currentTimeMillis();
        if (now - lastThemeCheckMs > THEME_CACHE_TTL_MS) {
            cachedIsLightTheme = Theme.isLight();
            lastThemeCheckMs = now;
        }
        return cachedIsLightTheme;
    }

    private static void drawCornerBadge(Canvas canvas, float avatarX, float avatarY, float avatarW,
                                        float boundsW, float boundsH, float density,
                                        boolean avatarOnRight, float alpha) {
        if (!isAlphaVisible(alpha)) return;
        float avatarWidthDp = density > 0f ? (avatarW / density) : 50f;
        float diameter = computeBadgeDiameterDp(avatarWidthDp) * density;
        float radius = diameter * 0.5f;
        float cx = computeBadgeCenterX(avatarX, avatarW, radius, boundsW, avatarOnRight);
        float cy = computeBadgeCenterY(avatarY, radius, boundsH);

        int alphaInt = toPaintAlpha(alpha);
        float ringStroke = BADGE_RING_STROKE_DP * density;
        BadgePaints.FILL.setColor(BADGE_BLUE);
        BadgePaints.FILL.setAlpha(alphaInt);
        BadgePaints.RING.setStrokeWidth(ringStroke);
        BadgePaints.RING.setColor(resolveIsLightTheme() ? RING_LIGHT : RING_DARK);
        BadgePaints.RING.setAlpha(alphaInt);

        canvas.drawCircle(cx, cy, radius, BadgePaints.FILL);
        canvas.drawCircle(cx, cy, radius - ringStroke * 0.5f, BadgePaints.RING);
        drawMutualArrows(canvas, cx, cy, radius * 0.54f, 1.35f * density, Color.WHITE, alphaInt);
    }

    private static void drawMutualArrows(Canvas canvas, float cx, float cy, float halfSpan,
                                         float strokeWidth, int color, int alphaInt) {
        BadgePaints.ICON.setColor(color);
        BadgePaints.ICON.setAlpha(alphaInt);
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
                ? (avatarX + badgeRadius * 0.85f)
                : (avatarX + avatarW - badgeRadius * 0.85f);
        float minX = badgeRadius + 1f;
        float maxX = Math.max(minX, canvasW - badgeRadius - 1f);
        return Math.max(minX, Math.min(cx, maxX));
    }

    static float computeBadgeCenterY(float avatarY, float badgeRadius, float canvasH) {
        float cy = avatarY + badgeRadius * 0.85f;
        float minY = badgeRadius + 1f;
        float maxY = Math.max(minY, canvasH - badgeRadius - 1f);
        return Math.max(minY, Math.min(cy, maxY));
    }

    static float[] computeVisualAvatarBounds(float left, float top, float width, float height,
                                             float translationX, float translationY,
                                             float scaleX, float scaleY,
                                             float pivotX, float pivotY) {
        float tx = Float.isFinite(translationX) ? translationX : 0f;
        float ty = Float.isFinite(translationY) ? translationY : 0f;
        float sx = Float.isFinite(scaleX) ? scaleX : 1f;
        float sy = Float.isFinite(scaleY) ? scaleY : 1f;
        float px = Float.isFinite(pivotX) ? pivotX : width * 0.5f;
        float py = Float.isFinite(pivotY) ? pivotY : height * 0.5f;

        float x0 = left + tx + px - px * sx;
        float x1 = left + tx + px + (width - px) * sx;
        float y0 = top + ty + py - py * sy;
        float y1 = top + ty + py + (height - py) * sy;

        return new float[]{
                Math.min(x0, x1),
                Math.min(y0, y1),
                Math.abs(x1 - x0),
                Math.abs(y1 - y0)
        };
    }

    static boolean resolveAvatarOnRight(float avatarX, float avatarW, float boundsW, boolean isParentRtl) {
        if (boundsW <= 0f || boundsW <= avatarW * 1.5f) {
            return isParentRtl;
        }
        return (avatarX + avatarW * 0.5f) > (boundsW * 0.5f);
    }

    static long resolveOriginalDialogId(long argDialogId, Long beforeHookId, Long disableStoriesOrigId) {
        if (argDialogId != 0L) return argDialogId;
        if (beforeHookId != null && beforeHookId != 0L) return beforeHookId;
        if (disableStoriesOrigId != null && disableStoriesOrigId != 0L) return disableStoriesOrigId;
        return 0L;
    }

    static float combineAlpha(float a, float b) {
        return clamp01(a) * clamp01(b);
    }

    static boolean isAlphaVisible(float alpha) {
        return Float.isFinite(alpha) && alpha > MIN_VISIBLE_ALPHA;
    }

    static int toPaintAlpha(float alpha) {
        return Math.round(clamp01(alpha) * 255f);
    }

    private static float clamp01(float v) {
        if (!Float.isFinite(v) || v <= 0f) return 0f;
        return Math.min(1f, v);
    }

    static Method findNonFrameworkMethod(Class<?> cls, String name, Class<?>... params) {
        Method m = ReflectHelper.findMethodInHierarchy(cls, name, params);
        if (m == null) return null;
        Class<?> declaring = m.getDeclaringClass();
        if (declaring == ViewGroup.class || declaring == View.class || declaring == FrameLayout.class) {
            return null;
        }
        return m;
    }

    static Field findUniqueFieldOfType(Class<?> cls, String preferredName, Class<?> exactType) {
        if (cls == null || exactType == null) return null;
        if (preferredName != null) {
            Field named = ReflectHelper.findFieldIfExists(cls, preferredName);
            if (named != null && !Modifier.isStatic(named.getModifiers()) && named.getType() == exactType) {
                named.setAccessible(true);
                return named;
            }
        }
        Field unique = null;
        int matches = 0;
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType() == exactType) {
                    unique = f;
                    matches++;
                    if (matches > 1) return null;
                }
            }
        }
        if (matches == 1 && unique != null) {
            unique.setAccessible(true);
            return unique;
        }
        return null;
    }

    private static float[] computeChildVisualBounds(View child) {
        return computeVisualAvatarBounds(
                child.getLeft(),
                child.getTop(),
                child.getWidth(),
                child.getHeight(),
                child.getTranslationX(),
                child.getTranslationY(),
                child.getScaleX(),
                child.getScaleY(),
                child.getPivotX(),
                child.getPivotY()
        );
    }

    private static View findAvatarChildView(ViewGroup cell, float density, boolean preferRightmost) {
        View best = null;
        float bestEdge = preferRightmost ? Float.NEGATIVE_INFINITY : Float.POSITIVE_INFINITY;
        int count = cell.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = cell.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE
                    || !isAlphaVisible(child.getAlpha())) {
                continue;
            }
            float[] bounds = computeChildVisualBounds(child);
            if (!isEligibleAvatarSize(bounds[2], bounds[3], density)) continue;
            float edge = bounds[0];
            if (best == null || (preferRightmost ? edge > bestEdge : edge < bestEdge)) {
                best = child;
                bestEdge = edge;
            }
        }
        return best;
    }

    private static Field resolveUserCellCurrentObjectField(Class<?> userCellCls) {
        if (userCellCls == null) return null;
        String mapped = Obfuscate.getFieldName("UserCell", "currentObject");
        Field f = ReflectHelper.findFieldIfExists(userCellCls, mapped);
        if (f == null && !"currentObject".equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(userCellCls, "currentObject");
        }
        if (f != null) {
            f.setAccessible(true);
        }
        return f;
    }

    private static Object readUserCellCurrentObject(ViewGroup cell) {
        Field f = cachedUserCellObjField;
        if (f == null) return null;
        try {
            return f.get(cell);
        } catch (Throwable ignored) {
            return null;
        }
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
            Class<?> irCls = ClassLoad.getClass(ClassNames.IMAGE_RECEIVER, Utils.classLoader, false);
            if (irCls == null) {
                irCls = ir.getClass();
            }
            imgXField = findFieldWithFallback(irCls, "ImageReceiver", "imageX", "imageX");
            imgYField = findFieldWithFallback(irCls, "ImageReceiver", "imageY", "imageY");
            imgWField = findFieldWithFallback(irCls, "ImageReceiver", "imageW", "imageW");
            imgHField = findFieldWithFallback(irCls, "ImageReceiver", "imageH", "imageH");

            String pvMapped = Obfuscate.getFieldName("ImageReceiver", "parentView");
            imgParentViewField = findUniqueFieldOfType(irCls, pvMapped, View.class);
            if (imgParentViewField == null && !"parentView".equals(pvMapped)) {
                imgParentViewField = findUniqueFieldOfType(irCls, "parentView", View.class);
            }

            Field visField = ReflectHelper.findFieldIfExists(irCls, "isVisible");
            if (visField != null && visField.getType() == boolean.class) {
                visField.setAccessible(true);
                imgVisibleField = visField;
            }
            Field alphaField = ReflectHelper.findFieldIfExists(irCls, "overrideAlpha");
            if (alphaField != null && alphaField.getType() == float.class) {
                alphaField.setAccessible(true);
                imgAlphaField = alphaField;
            }

            imgGetXMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageX");
            imgGetYMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageY");
            imgGetWMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageWidth");
            imgGetHMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageHeight");

            Method getPv = ReflectHelper.findMethodInHierarchy(irCls, "getParentView");
            if (getPv != null && getPv.getParameterCount() == 0
                    && View.class.isAssignableFrom(getPv.getReturnType())) {
                imgGetParentViewMethod = getPv;
            }
            Method getVis = ReflectHelper.findMethodInHierarchy(irCls, "getVisible");
            if (getVis != null && getVis.getParameterCount() == 0
                    && getVis.getReturnType() == boolean.class) {
                imgGetVisibleMethod = getVis;
            }
            Method getAlpha = ReflectHelper.findMethodInHierarchy(irCls, "getAlpha");
            if (getAlpha != null && getAlpha.getParameterCount() == 0
                    && getAlpha.getReturnType() == float.class) {
                imgGetAlphaMethod = getAlpha;
            }
            imageReceiverScanned = true;
        }
    }

    private static void ensureParamsReflection(Class<?> paramsCls) {
        if (paramsReflectionScanned || paramsCls == null) return;
        synchronized (MutualContactBadge.class) {
            if (paramsReflectionScanned) return;
            paramsOrigRectField = findUniqueFieldOfType(paramsCls, "originalAvatarRect", RectF.class);
            Field alphaF = ReflectHelper.findFieldIfExists(paramsCls, "alpha");
            if (alphaF != null && !Modifier.isStatic(alphaF.getModifiers()) && alphaF.getType() == float.class) {
                alphaF.setAccessible(true);
                paramsAlphaField = alphaF;
            }
            paramsReflectionScanned = true;
        }
    }

    private static View readImageReceiverParentView(Object ir) {
        try {
            if (imgParentViewField != null) {
                Object v = imgParentViewField.get(ir);
                if (v instanceof View) return (View) v;
            }
            if (imgGetParentViewMethod != null) {
                Object v = imgGetParentViewMethod.invoke(ir);
                if (v instanceof View) return (View) v;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isImageReceiverVisible(Object ir) {
        try {
            if (imgVisibleField != null) {
                return imgVisibleField.getBoolean(ir);
            }
            if (imgGetVisibleMethod != null) {
                Object v = imgGetVisibleMethod.invoke(ir);
                if (v instanceof Boolean) return (Boolean) v;
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static float readImageReceiverAlpha(Object ir) {
        try {
            if (imgAlphaField != null) {
                return imgAlphaField.getFloat(ir);
            }
            if (imgGetAlphaMethod != null) {
                Object v = imgGetAlphaMethod.invoke(ir);
                if (v instanceof Float) return (Float) v;
            }
        } catch (Throwable ignored) {
        }
        return 1f;
    }

    private static RectF readParamsOriginalRect(Object params) {
        if (params == null || paramsOrigRectField == null) return null;
        try {
            Object v = paramsOrigRectField.get(params);
            if (v instanceof RectF) return (RectF) v;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static float readParamsAlpha(Object params) {
        if (params == null || paramsAlphaField == null) return 1f;
        try {
            return paramsAlphaField.getFloat(params);
        } catch (Throwable ignored) {
        }
        return 1f;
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
            drawMutualArrows(canvas, iconCx, textCenterY, iconSize * 0.44f, 1.25f * density, Color.WHITE, 255);

            if (labelW > 0f) {
                labelPaint.setColor(Color.WHITE);
                Paint.FontMetrics lfm = labelPaint.getFontMetrics();
                float labelBaseline = textCenterY - (lfm.ascent + lfm.descent) * 0.5f;
                canvas.drawText(label, left + padH + iconSize + textGap, labelBaseline, labelPaint);
            }
        }
    }
}
