package com.magiii.televipnext.features.media;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Displays media file sizes in chat messages and albums:
 * compact corner badges for photos, videos, GIFs, and document thumbnails,
 * and inline duration labels for round video messages, voice messages, and music.
 */
public class ShowMediaFileSize {

    public static boolean loaded;

    private static final int KIND_PHOTO = MediaFileSizeConfig.KIND_PHOTO;
    private static final int KIND_VIDEO = MediaFileSizeConfig.KIND_VIDEO;
    private static final int KIND_GIF = MediaFileSizeConfig.KIND_GIF;
    private static final int KIND_DOCUMENT = MediaFileSizeConfig.KIND_DOCUMENT;
    private static final int KIND_STICKER = MediaFileSizeConfig.KIND_STICKER;

    private static final float MIN_MEDIA_SIDE_DP = 48f;
    private static final float COMPACT_WIDTH_DP = 96f;
    private static final float PILL_MARGIN_DP = MediaFileSizeConfig.PILL_MARGIN_DP;
    private static final float ALBUM_ROW_TOLERANCE_DP = 4f;
    private static final float REACTIONS_BELOW_MIN_GAP_DP = 24f;

    private static final CachedMediaInfo NONE = new CachedMediaInfo(null, 0, false);
    private static final WeakHashMap<Object, CachedMediaInfo> SIZE_CACHE = new WeakHashMap<>();
    private static final WeakHashMap<Object, DurationPatch> PATCHED_DURATIONS = new WeakHashMap<>();

    private static final Paint BG_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final TextPaint TEXT_PAINT = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF PILL_RECT = new RectF();

    static {
        BG_PAINT.setColor(Color.argb(122, 0, 0, 0));
        TEXT_PAINT.setColor(Color.WHITE);
        TEXT_PAINT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private static volatile boolean cellReflectionInitialized;
    private static volatile boolean msgReflectionInitialized;
    private static volatile boolean ownerReflectionInitialized;
    private static volatile boolean groupReflectionInitialized;

    private static Method getMessageObjectMethod;
    private static Field currentMessageObjectField;
    private static Field photoImageField;
    private static Field drawPhotoImageField;
    private static Field timeWidthField;
    private static Field currentTimeStringField;
    private static Field currentMessagesGroupField;
    private static Field mediaBackgroundField;
    private static Field drawTimeField;
    private static Field forceNotDrawTimeField;
    private static Field currentPositionField;
    private static Field positionLastField;
    private static Field durationLayoutField;
    private static Field timeWidthAudioField;
    private static Field infoLayoutField;
    private static Field videoInfoLayoutField;
    private static Field autoPlayingMediaField;
    private static Field loadingProgressLayoutField;
    private static Method shouldDrawTimeOnMediaMethod;
    private static Method getBgBottomMethod;
    private static Field groupMessagesField;

    private static final class DurationPatch {
        final String baseText;
        final WeakReference<StaticLayout> originalRef;

        DurationPatch(String baseText, StaticLayout originalLayout) {
            this.baseText = baseText;
            this.originalRef = originalLayout != null ? new WeakReference<>(originalLayout) : null;
        }
    }

    private static Field imgXField;
    private static Field imgYField;
    private static Field imgWField;
    private static Field imgHField;
    private static Field imgVisibleField;
    private static Method imgGetXMethod;
    private static Method imgGetYMethod;
    private static Method imgGetWMethod;
    private static Method imgGetHMethod;
    private static Method imgGetVisibleMethod;

    private static Field messageOwnerField;
    private static Method msgGetSizeMethod;
    private static Method msgIsVoiceMethod;
    private static Method msgIsMusicMethod;
    private static Method msgIsOutOwnerMethod;

    private static Field ownerMediaField;
    private static Field ownerAttachPathField;
    private static Field ownerIdField;
    private static Field ownerOutField;
    private static Field ownerPostField;
    private static Field ownerMessageField;
    private static Field ownerInvertMediaField;
    private static Field ownerReactionsField;

    private static final class CachedMediaInfo {
        final String label;
        final int kind;
        final boolean hasThumb;

        CachedMediaInfo(String label, int kind, boolean hasThumb) {
            this.label = label;
            this.kind = kind;
            this.hasThumb = hasThumb;
        }
    }

    public static void init() {
        if (loaded) return;
        loaded = true;
        try {
            Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL);
            if (cellCls == null) return;

            initOverlayHook(cellCls);
            initDurationHook(cellCls);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void initOverlayHook(Class<?> cellCls) {
        String drawOverlaysName = Obfuscate.getMethodName("ChatMessageCell", "drawOverlays");
        boolean hasDrawOverlays = drawOverlaysName != null
                && ReflectHelper.findMethodExactIfExists(cellCls, drawOverlaysName, Canvas.class) != null;

        String hookMethodName = hasDrawOverlays ? drawOverlaysName : "onDraw";
        if (ReflectHelper.findMethodExactIfExists(cellCls, hookMethodName, Canvas.class) == null) {
            return;
        }

        HMethod.hookMethod(cellCls, hookMethodName, Canvas.class, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                MediaFileSizeConfig.Config cfg = MediaFileSizeConfig.load();
                if (!cfg.enabled) {
                    return;
                }
                Object cell = param.thisObject;
                if (!(cell instanceof View) || param.args == null || param.args.length == 0
                        || !(param.args[0] instanceof Canvas)) {
                    return;
                }
                try {
                    drawBadge(cell, (Canvas) param.args[0], cfg);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void initDurationHook(Class<?> cellCls) {
        Method target = findMethodWithFallback(cellCls, "ChatMessageCell",
                "updatePlayingMessageProgress", "updatePlayingMessageProgress");
        if (target == null) return;

        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                Object cell = param.thisObject;
                if (cell == null) return;
                try {
                    patchPlayingDuration(cell, MediaFileSizeConfig.load());
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void ensureCellReflection(Object cell) {
        if (cellReflectionInitialized) return;
        synchronized (ShowMediaFileSize.class) {
            if (cellReflectionInitialized) return;
            Class<?> cellCls = cell.getClass();

            getMessageObjectMethod = findMethodWithFallback(cellCls, "ChatMessageCell", "getMessageObject", "getMessageObject");
            currentMessageObjectField = findFieldWithFallback(cellCls, "ChatMessageCell", "currentMessageObject", "currentMessageObject");

            photoImageField = findFieldWithFallback(cellCls, "ChatMessageCell", "photoImage", "photoImage");
            drawPhotoImageField = findFieldWithFallback(cellCls, "ChatMessageCell", "drawPhotoImage", "drawPhotoImage");
            timeWidthField = findFieldWithFallback(cellCls, "ChatMessageCell", "timeWidth", "timeWidth");
            currentTimeStringField = findFieldWithFallback(cellCls, "ChatMessageCell", "currentTimeString", "currentTimeString");
            currentMessagesGroupField = findFieldWithFallback(cellCls, "ChatMessageCell", "currentMessagesGroup", "currentMessagesGroup");
            mediaBackgroundField = findFieldWithFallback(cellCls, "ChatMessageCell", "mediaBackground", "mediaBackground");
            drawTimeField = findFieldWithFallback(cellCls, "ChatMessageCell", "drawTime", "drawTime");
            forceNotDrawTimeField = findFieldWithFallback(cellCls, "ChatMessageCell", "forceNotDrawTime", "forceNotDrawTime");
            currentPositionField = findFieldWithFallback(cellCls, "ChatMessageCell", "currentPosition", "currentPosition");
            durationLayoutField = findFieldWithFallback(cellCls, "ChatMessageCell", "durationLayout", "durationLayout");
            timeWidthAudioField = findFieldWithFallback(cellCls, "ChatMessageCell", "timeWidthAudio", "timeWidthAudio");
            infoLayoutField = ReflectHelper.findFieldIfExists(cellCls, "infoLayout");
            videoInfoLayoutField = ReflectHelper.findFieldIfExists(cellCls, "videoInfoLayout");
            autoPlayingMediaField = ReflectHelper.findFieldIfExists(cellCls, "autoPlayingMedia");
            loadingProgressLayoutField = ReflectHelper.findFieldIfExists(cellCls, "loadingProgressLayout");
            shouldDrawTimeOnMediaMethod = findZeroArgMethod(cellCls, "shouldDrawTimeOnMedia", boolean.class);
            getBgBottomMethod = findZeroArgMethod(cellCls, "getBackgroundDrawableBottom", int.class);

            Class<?> irCls = null;
            try {
                if (photoImageField != null) {
                    Object ir = photoImageField.get(cell);
                    if (ir != null) irCls = ir.getClass();
                }
            } catch (Throwable ignored) {
            }
            if (irCls == null) {
                irCls = ClassLoad.getClass(ClassNames.IMAGE_RECEIVER);
            }
            if (irCls != null) {
                imgXField = findFieldWithFallback(irCls, "ImageReceiver", "imageX", "imageX");
                imgYField = findFieldWithFallback(irCls, "ImageReceiver", "imageY", "imageY");
                imgWField = findFieldWithFallback(irCls, "ImageReceiver", "imageW", "imageW");
                imgHField = findFieldWithFallback(irCls, "ImageReceiver", "imageH", "imageH");
                imgVisibleField = findFieldWithFallback(irCls, "ImageReceiver", "isVisible", "isVisible");

                imgGetXMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageX");
                imgGetYMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageY");
                imgGetWMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageWidth");
                imgGetHMethod = ReflectHelper.findMethodInHierarchy(irCls, "getImageHeight");
                imgGetVisibleMethod = ReflectHelper.findMethodInHierarchy(irCls, "getVisible");
            }

            cellReflectionInitialized = true;
        }
    }

    private static void ensureMessageObjectReflection(Object msgObj) {
        if (msgReflectionInitialized || msgObj == null) return;
        synchronized (ShowMediaFileSize.class) {
            if (msgReflectionInitialized) return;
            Class<?> msgCls = msgObj.getClass();
            messageOwnerField = findFieldWithFallback(msgCls, "MessageObject", "messageOwner", "messageOwner");
            msgGetSizeMethod = findMethodWithFallback(msgCls, "MessageObject", "getSize", "getSize");
            msgIsVoiceMethod = findMethodWithFallback(msgCls, "MessageObject", "isVoice", "isVoice");
            msgIsMusicMethod = findMethodWithFallback(msgCls, "MessageObject", "isMusic", "isMusic");
            msgIsOutOwnerMethod = findZeroArgMethod(msgCls, "isOutOwner", boolean.class);
            msgReflectionInitialized = true;
        }
    }

    private static void ensureOwnerReflection(Object owner) {
        if (ownerReflectionInitialized || owner == null) return;
        synchronized (ShowMediaFileSize.class) {
            if (ownerReflectionInitialized) return;
            Class<?> ownerCls = owner.getClass();
            ownerAttachPathField = findFieldWithFallback(ownerCls, "TLRPC$Message", "attachPath", "attachPath");
            ownerMediaField = findFieldWithFallback(ownerCls, "TLRPC$Message", "media", "media");
            if (ownerMediaField == null) {
                ownerMediaField = findInstanceFieldByTypeSimpleNameContains(ownerCls, "MessageMedia");
            }
            ownerIdField = ReflectHelper.findFieldIfExists(ownerCls, "id");
            ownerOutField = ReflectHelper.findFieldIfExists(ownerCls, "out");
            ownerPostField = ReflectHelper.findFieldIfExists(ownerCls, "post");
            ownerMessageField = ReflectHelper.findFieldIfExists(ownerCls, "message");
            ownerInvertMediaField = ReflectHelper.findFieldIfExists(ownerCls, "invert_media");
            ownerReactionsField = ReflectHelper.findFieldIfExists(ownerCls, "reactions");
            ownerReflectionInitialized = true;
        }
    }

    private static void ensureGroupReflection(Object group, Class<?> msgObjCls) {
        if (groupReflectionInitialized || group == null || msgObjCls == null) return;
        synchronized (ShowMediaFileSize.class) {
            if (groupReflectionInitialized) return;
            Class<?> groupCls = group.getClass();
            Field direct = ReflectHelper.findFieldIfExists(groupCls, "messages");
            if (direct != null && List.class.isAssignableFrom(direct.getType())) {
                direct.setAccessible(true);
                groupMessagesField = direct;
                groupReflectionInitialized = true;
                return;
            }
            Field bestField = null;
            int bestSize = -1;
            boolean sawAnyListField = false;
            for (Class<?> c = groupCls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || !List.class.isAssignableFrom(f.getType())) {
                        continue;
                    }
                    sawAnyListField = true;
                    try {
                        f.setAccessible(true);
                        Object val = f.get(group);
                        if (val instanceof List<?>) {
                            List<?> list = (List<?>) val;
                            if (!list.isEmpty() && msgObjCls.isInstance(list.get(0)) && list.size() > bestSize) {
                                bestSize = list.size();
                                bestField = f;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (bestField != null || !sawAnyListField) {
                groupMessagesField = bestField;
                groupReflectionInitialized = true;
            }
        }
    }

    private static Method findZeroArgMethod(Class<?> cls, String name, Class<?> retType) {
        if (cls == null || name == null) return null;
        Method m = ReflectHelper.findMethodInHierarchy(cls, name);
        if (m != null && m.getReturnType() == retType) {
            m.setAccessible(true);
            return m;
        }
        return null;
    }

    private static Field findInstanceFieldByTypeSimpleNameContains(Class<?> startCls, String token) {
        for (Class<?> c = startCls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType().getSimpleName().contains(token)) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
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

    private static Method findMethodWithFallback(Class<?> cls, String mapClass, String mapKey, String fallbackName) {
        if (cls == null) return null;
        String mapped = Obfuscate.getMethodName(mapClass, mapKey);
        Method m = ReflectHelper.findMethodInHierarchy(cls, mapped);
        if (m == null && fallbackName != null && !fallbackName.equals(mapped)) {
            m = ReflectHelper.findMethodInHierarchy(cls, fallbackName);
        }
        return m;
    }

    private static void drawBadge(Object cell, Canvas canvas, MediaFileSizeConfig.Config cfg) throws Throwable {
        ensureCellReflection(cell);

        Object msgObj = readMessageObject(cell);
        if (msgObj == null) return;

        CachedMediaInfo info = getOrResolveMediaInfo(msgObj);
        if (info == NONE || info.label == null
                || !MediaFileSizeConfig.isOverlayBadgeKind(info.kind)
                || !cfg.isKindEnabled(info.kind)) {
            return;
        }

        if (photoImageField == null) return;
        Object photoImage = photoImageField.get(cell);
        if (photoImage == null) return;

        if (drawPhotoImageField != null) {
            if (!drawPhotoImageField.getBoolean(cell)) return;
        } else if (info.kind == KIND_DOCUMENT && !info.hasThumb) {
            return;
        }

        if (!isImageReceiverVisible(photoImage)) return;

        float imageX = readFloat(photoImage, imgXField, imgGetXMethod);
        float imageY = readFloat(photoImage, imgYField, imgGetYMethod);
        float imageW = readFloat(photoImage, imgWField, imgGetWMethod);
        float imageH = readFloat(photoImage, imgHField, imgGetHMethod);

        View view = (View) cell;
        float density = view.getResources().getDisplayMetrics().density;
        if (density <= 0f) density = 1f;

        if (imageW < MIN_MEDIA_SIDE_DP * density || imageH < MIN_MEDIA_SIDE_DP * density) return;
        if (imageX < -PILL_MARGIN_DP * density || imageY < -PILL_MARGIN_DP * density
                || imageX >= view.getWidth() || imageY >= view.getHeight()) {
            return;
        }

        Object group = readMessagesGroup(cell);
        boolean inAlbum = (group != null && info.kind != KIND_DOCUMENT);

        float textSize;
        float padH;
        float pillH;
        if (inAlbum) {
            // Keep one uniform, balanced pill spec across all tiles of an album so narrow
            // and wide columns never show mismatched badge sizes side-by-side.
            textSize = 9.5f * density;
            padH = 5f * density;
            pillH = 16f * density;
        } else {
            boolean compact = imageW < COMPACT_WIDTH_DP * density;
            textSize = (compact ? 9.5f : 10.5f) * density;
            padH = (compact ? 4.5f : 5.5f) * density;
            pillH = (compact ? 15f : 17f) * density;
        }
        float margin = PILL_MARGIN_DP * density;
        float rightClearance = (inAlbum && info.kind == KIND_VIDEO) ? (16f * density) : margin;

        TEXT_PAINT.setTextSize(textSize);
        float textW = TEXT_PAINT.measureText(info.label);
        float pillW = textW + padH * 2f;

        if (margin + pillW + rightClearance > imageW) {
            textSize = 8.5f * density;
            padH = 3.5f * density;
            pillH = 14f * density;
            TEXT_PAINT.setTextSize(textSize);
            textW = TEXT_PAINT.measureText(info.label);
            pillW = textW + padH * 2f;
            if (pillW + PILL_MARGIN_DP * density > imageW) {
                return;
            }
        }

        float top = resolveBadgeTop(
                cell, msgObj, view, group, inAlbum, info,
                imageX, imageY, imageW, imageH,
                pillW, pillH, margin, density);
        if (Float.isNaN(top)) return;

        float left = imageX + margin;
        PILL_RECT.set(left, top, left + pillW, top + pillH);
        float radius = pillH * 0.5f;

        Paint.FontMetrics fm = TEXT_PAINT.getFontMetrics();
        float textBaseline = PILL_RECT.centerY() - (fm.ascent + fm.descent) * 0.5f;

        canvas.save();
        canvas.clipRect(imageX, imageY, imageX + imageW, imageY + imageH);
        canvas.drawRoundRect(PILL_RECT, radius, radius, BG_PAINT);
        canvas.drawText(info.label, left + padH, textBaseline, TEXT_PAINT);
        canvas.restore();
    }

    private static CachedMediaInfo getOrResolveMediaInfo(Object msgObj) {
        CachedMediaInfo info;
        synchronized (SIZE_CACHE) {
            info = SIZE_CACHE.get(msgObj);
        }
        if (info == null) {
            info = resolveMediaInfo(msgObj);
            synchronized (SIZE_CACHE) {
                SIZE_CACHE.put(msgObj, info);
            }
        }
        return info;
    }

    private static float resolveBadgeTop(
            Object cell, Object msgObj, View view, Object group, boolean inAlbum, CachedMediaInfo info,
            float imageX, float imageY, float imageW, float imageH,
            float pillW, float pillH, float margin, float density) {
        if (info.kind == KIND_DOCUMENT) {
            return imageY + imageH - margin - pillH;
        }
        boolean hasTopLeftOverlay = hasTopLeftVideoOverlay(cell, info, inAlbum);
        if (inAlbum && !hasTopLeftOverlay) {
            return MediaFileSizeConfig.resolveBadgeTopPx(
                    info.kind, imageY, imageH, pillH, margin, density,
                    true, false, false);
        }
        boolean collides = inAlbum
                ? collidesWithAlbumTimePill(
                        cell, msgObj, view, group,
                        imageX, imageY, imageW, imageH,
                        pillW, pillH, margin, density)
                : collidesWithSingleMediaTimePill(
                        cell, msgObj, info,
                        imageX, imageY, imageW, imageH,
                        pillW, pillH, margin, density);
        return MediaFileSizeConfig.resolveBadgeTopPx(
                info.kind, imageY, imageH, pillH, margin, density,
                inAlbum, hasTopLeftOverlay, collides);
    }

    private static boolean hasTopLeftVideoOverlay(Object cell, CachedMediaInfo info, boolean inAlbum) {
        if (info.kind != KIND_VIDEO) {
            return false;
        }
        try {
            if (inAlbum) {
                if (videoInfoLayoutField != null && videoInfoLayoutField.get(cell) != null) {
                    return true;
                }
                if (loadingProgressLayoutField != null && loadingProgressLayoutField.get(cell) != null) {
                    return true;
                }
                if (autoPlayingMediaField != null && autoPlayingMediaField.getBoolean(cell)) {
                    return infoLayoutField == null || infoLayoutField.get(cell) != null;
                }
                return false;
            }
            if (infoLayoutField != null && videoInfoLayoutField != null) {
                return infoLayoutField.get(cell) != null || videoInfoLayoutField.get(cell) != null;
            }
        } catch (Throwable ignored) {
        }
        return !inAlbum;
    }

    private static boolean collidesWithSingleMediaTimePill(
            Object cell, Object msgObj, CachedMediaInfo info,
            float imageX, float imageY, float imageW, float imageH,
            float pillW, float pillH, float margin, float density) {
        int timeW = readTimeWidth(cell);
        if (timeW <= 0 || !hasNonEmptyTimeString(cell)) {
            return false;
        }
        if (info.kind == KIND_STICKER) {
            if (drawTimeField != null) {
                try {
                    if (!drawTimeField.getBoolean(cell)) return false;
                } catch (Throwable ignored) {
                }
            }
        } else if (!isSingleMediaTimeDrawnOnPhoto(cell, msgObj, imageY, imageH, density)) {
            return false;
        }
        boolean isOutOwner = readIsOutOwner(msgObj);
        float badgeLeft = imageX + margin;
        float badgeBottom = imageY + imageH - margin;
        return MediaFileSizeConfig.collidesWithTimePill(
                badgeLeft, badgeBottom - pillH, badgeLeft + pillW, badgeBottom,
                imageX + imageW, imageY + imageH,
                timeW, isOutOwner, margin, density);
    }

    private static boolean collidesWithAlbumTimePill(
            Object cell, Object msgObj, View view, Object group,
            float imageX, float imageY, float imageW, float imageH,
            float pillW, float pillH, float margin, float density) {
        if (!(view.getParent() instanceof ViewGroup)) {
            return false;
        }
        ViewGroup parent = (ViewGroup) view.getParent();
        Class<?> cellCls = cell.getClass();
        float rowTol = ALBUM_ROW_TOLERANCE_DP * density;

        View explicitLastView = null;
        float explicitLastRight = 0f;
        float explicitLastBottom = 0f;

        View bestBotRightView = null;
        float bestBotRightX = -Float.MAX_VALUE;
        float bestBotRightY = -Float.MAX_VALUE;

        View bestTopLeftView = null;
        float bestTopLeftX = Float.MAX_VALUE;
        float bestTopLeftY = Float.MAX_VALUE;

        int visibleGroupCount = 0;
        int childCount = parent.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View sib = parent.getChildAt(i);
            if (sib == null || sib.getVisibility() != View.VISIBLE || sib.getAlpha() <= 0f
                    || !cellCls.isInstance(sib)) {
                continue;
            }
            if (sib != view && readMessagesGroup(sib) != group) {
                continue;
            }
            float sibImgX;
            float sibImgY;
            float sibImgW;
            float sibImgH;
            if (sib == view) {
                sibImgX = imageX;
                sibImgY = imageY;
                sibImgW = imageW;
                sibImgH = imageH;
            } else {
                try {
                    if (drawPhotoImageField != null && !drawPhotoImageField.getBoolean(sib)) {
                        continue;
                    }
                    Object sibPhoto = photoImageField != null ? photoImageField.get(sib) : null;
                    if (sibPhoto == null) continue;
                    sibImgX = readFloat(sibPhoto, imgXField, imgGetXMethod);
                    sibImgY = readFloat(sibPhoto, imgYField, imgGetYMethod);
                    sibImgW = readFloat(sibPhoto, imgWField, imgGetWMethod);
                    sibImgH = readFloat(sibPhoto, imgHField, imgGetHMethod);
                } catch (Throwable ignored) {
                    continue;
                }
                if (sibImgW <= 0f || sibImgH <= 0f) {
                    continue;
                }
            }

            float sibLeft = sib.getLeft() + sib.getTranslationX() + sibImgX;
            float sibTop = sib.getTop() + sib.getTranslationY() + sibImgY;
            float sibRight = sibLeft + sibImgW;
            float sibBottom = sibTop + sibImgH;

            visibleGroupCount++;

            if (isExplicitLastPosition(sib)) {
                explicitLastView = sib;
                explicitLastRight = sibRight;
                explicitLastBottom = sibBottom;
            }

            if (bestBotRightView == null
                    || sibBottom > bestBotRightY + rowTol
                    || (Math.abs(sibBottom - bestBotRightY) <= rowTol && sibRight > bestBotRightX)) {
                bestBotRightView = sib;
                bestBotRightX = sibRight;
                bestBotRightY = sibBottom;
            }

            if (bestTopLeftView == null
                    || sibTop < bestTopLeftY - rowTol
                    || (Math.abs(sibTop - bestTopLeftY) <= rowTol && sibLeft < bestTopLeftX)) {
                bestTopLeftView = sib;
                bestTopLeftX = sibLeft;
                bestTopLeftY = sibTop;
            }
        }

        View timeOwner;
        float ownerRight;
        float ownerBottom;
        if (currentPositionField != null && positionLastField != null) {
            if (explicitLastView == null) {
                return false;
            }
            timeOwner = explicitLastView;
            ownerRight = explicitLastRight;
            ownerBottom = explicitLastBottom;
        } else {
            if (bestBotRightView == null
                    || !isTrueAlbumLastTile(group, bestBotRightView, bestTopLeftView, visibleGroupCount)) {
                return false;
            }
            timeOwner = bestBotRightView;
            ownerRight = bestBotRightX;
            ownerBottom = bestBotRightY;
        }

        int ownerTimeW = readTimeWidth(timeOwner);
        if (ownerTimeW <= 0 || !hasNonEmptyTimeString(timeOwner)) {
            return false;
        }
        Object ownerMsg = (timeOwner == view) ? msgObj : readMessageObject(timeOwner);
        if (!isAlbumTimeDrawnOnPhoto(timeOwner, ownerMsg, group)) {
            return false;
        }

        float myLeft = view.getLeft() + view.getTranslationX() + imageX + margin;
        float myBottom = view.getTop() + view.getTranslationY() + imageY + imageH - margin;
        boolean isOutOwner = readIsOutOwner(ownerMsg);
        return MediaFileSizeConfig.collidesWithTimePill(
                myLeft, myBottom - pillH, myLeft + pillW, myBottom,
                ownerRight, ownerBottom,
                ownerTimeW, isOutOwner, margin, density);
    }

    private static Object readMessageObject(Object cell) {
        try {
            if (getMessageObjectMethod != null) {
                return getMessageObjectMethod.invoke(cell);
            }
            if (currentMessageObjectField != null) {
                return currentMessageObjectField.get(cell);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object readMessagesGroup(Object cell) {
        try {
            if (currentMessagesGroupField != null) {
                return currentMessagesGroupField.get(cell);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isImageReceiverVisible(Object photoImage) {
        try {
            if (imgVisibleField != null) {
                return imgVisibleField.getBoolean(photoImage);
            }
            if (imgGetVisibleMethod != null) {
                Object res = imgGetVisibleMethod.invoke(photoImage);
                if (res instanceof Boolean) return (Boolean) res;
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static float readFloat(Object target, Field field, Method getter) throws Throwable {
        if (field != null) {
            return field.getFloat(target);
        }
        if (getter != null) {
            Object val = getter.invoke(target);
            if (val instanceof Number) {
                return ((Number) val).floatValue();
            }
        }
        return 0f;
    }

    private static boolean isSingleMediaTimeDrawnOnPhoto(
            Object cell, Object msgObj, float imageY, float imageH, float density) {
        try {
            if (shouldDrawTimeOnMediaMethod != null) {
                if (!callBoolMethod(shouldDrawTimeOnMediaMethod, cell)) {
                    return false;
                }
                if (drawTimeField != null && forceNotDrawTimeField != null) {
                    if (!drawTimeField.getBoolean(cell) || forceNotDrawTimeField.getBoolean(cell)) {
                        return false;
                    }
                }
                return true;
            }
            if (mediaBackgroundField != null && !mediaBackgroundField.getBoolean(cell)) {
                return false;
            }
            if (drawTimeField != null && !drawTimeField.getBoolean(cell)) {
                return false;
            }
            if (forceNotDrawTimeField != null && forceNotDrawTimeField.getBoolean(cell)) {
                return false;
            }
            if (hasCaptionBelow(msgObj)) {
                return false;
            }
            if (hasNonChannelReactionsBelow(cell, msgObj, imageY, imageH, density)) {
                return false;
            }
            return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isAlbumTimeDrawnOnPhoto(Object timeOwner, Object ownerMsg, Object group) {
        try {
            if (albumHasCaptionBelow(group, ownerMsg)) {
                return false;
            }
            if (shouldDrawTimeOnMediaMethod != null) {
                return callBoolMethod(shouldDrawTimeOnMediaMethod, timeOwner);
            }
            if (mediaBackgroundField != null && !mediaBackgroundField.getBoolean(timeOwner)) {
                return false;
            }
            return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isExplicitLastPosition(Object cell) {
        if (currentPositionField == null) return false;
        try {
            Object pos = currentPositionField.get(cell);
            if (pos != null) {
                if (positionLastField == null) {
                    positionLastField = ReflectHelper.findFieldIfExists(pos.getClass(), "last");
                }
                return positionLastField != null && positionLastField.getBoolean(pos);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isTrueAlbumLastTile(
            Object group, View bestBotRightView, View bestTopLeftView, int visibleGroupCount) {
        Object botMsg = readMessageObject(bestBotRightView);
        if (botMsg == null) return false;
        List<?> messages = readGroupMessages(group, botMsg.getClass());
        if (messages == null || messages.size() <= 1) {
            return true;
        }
        int totalCount = messages.size();
        if (visibleGroupCount >= totalCount) {
            return true;
        }
        int idxBot = indexOfMessage(messages, botMsg);
        if (idxBot < 0) {
            return false;
        }
        if (bestTopLeftView != null && bestTopLeftView != bestBotRightView) {
            Object topMsg = readMessageObject(bestTopLeftView);
            int idxTop = indexOfMessage(messages, topMsg);
            if (idxTop >= 0 && idxTop != idxBot) {
                return MediaFileSizeConfig.isTrueAlbumLastIndex(idxTop, idxBot, totalCount);
            }
        }
        if (idxBot != 0 && idxBot != totalCount - 1) {
            return false;
        }
        int botId = readMessageId(botMsg);
        if (botId == 0) {
            return idxBot == totalCount - 1;
        }
        for (int i = 0; i < totalCount; i++) {
            Object m = messages.get(i);
            if (m == null || m == botMsg) continue;
            int otherId = readMessageId(m);
            if (otherId != 0 && MediaFileSizeConfig.isNewerMessageId(otherId, botId)) {
                return false;
            }
        }
        return true;
    }

    private static List<?> readGroupMessages(Object group, Class<?> msgObjCls) {
        if (group == null || msgObjCls == null) return null;
        ensureGroupReflection(group, msgObjCls);
        if (groupMessagesField == null) return null;
        try {
            Object val = groupMessagesField.get(group);
            if (val instanceof List<?>) {
                return (List<?>) val;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int indexOfMessage(List<?> messages, Object target) {
        if (messages == null || target == null) return -1;
        int n = messages.size();
        for (int i = 0; i < n; i++) {
            if (messages.get(i) == target) return i;
        }
        for (int i = 0; i < n; i++) {
            if (target.equals(messages.get(i))) return i;
        }
        return -1;
    }

    private static boolean albumHasCaptionBelow(Object group, Object fallbackMsgObj) {
        if (group != null && fallbackMsgObj != null) {
            List<?> messages = readGroupMessages(group, fallbackMsgObj.getClass());
            if (messages != null && !messages.isEmpty()) {
                for (int i = 0; i < messages.size(); i++) {
                    if (hasCaptionBelow(messages.get(i))) {
                        return true;
                    }
                }
                return false;
            }
        }
        return hasCaptionBelow(fallbackMsgObj);
    }

    private static boolean hasCaptionBelow(Object msgObj) {
        Object owner = readMessageOwner(msgObj);
        if (owner == null) return false;
        ensureOwnerReflection(owner);
        try {
            if (ownerMessageField == null) return false;
            Object text = ownerMessageField.get(owner);
            if (!(text instanceof CharSequence) || ((CharSequence) text).length() == 0) {
                return false;
            }
            boolean invertMedia = ownerInvertMediaField != null && ownerInvertMediaField.getBoolean(owner);
            return !invertMedia;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasNonChannelReactionsBelow(
            Object cell, Object msgObj, float imageY, float imageH, float density) {
        Object owner = readMessageOwner(msgObj);
        if (owner == null) return false;
        ensureOwnerReflection(owner);
        try {
            boolean isPost = ownerPostField != null && ownerPostField.getBoolean(owner);
            if (isPost) return false;
            if (ownerReactionsField == null || ownerReactionsField.get(owner) == null) {
                return false;
            }
            int bgBottom = readBgBottom(cell);
            return bgBottom > 0 && (bgBottom - (imageY + imageH)) >= REACTIONS_BELOW_MIN_GAP_DP * density;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean readIsOutOwner(Object msgObj) {
        if (msgObj == null) return false;
        ensureMessageObjectReflection(msgObj);
        if (msgIsOutOwnerMethod != null) {
            return callBoolMethod(msgIsOutOwnerMethod, msgObj);
        }
        Object owner = readMessageOwner(msgObj);
        if (owner == null) return false;
        ensureOwnerReflection(owner);
        try {
            boolean out = ownerOutField != null && ownerOutField.getBoolean(owner);
            boolean post = ownerPostField != null && ownerPostField.getBoolean(owner);
            return out && !post;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object readMessageOwner(Object msgObj) {
        if (msgObj == null) return null;
        ensureMessageObjectReflection(msgObj);
        try {
            return messageOwnerField != null ? messageOwnerField.get(msgObj) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int readMessageId(Object msgObj) {
        Object owner = readMessageOwner(msgObj);
        if (owner == null) return 0;
        ensureOwnerReflection(owner);
        try {
            return ownerIdField != null ? ownerIdField.getInt(owner) : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int readBgBottom(Object cell) {
        if (getBgBottomMethod == null || cell == null) return 0;
        try {
            Object v = getBgBottomMethod.invoke(cell);
            return v instanceof Integer ? (Integer) v : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static boolean hasNonEmptyTimeString(Object cell) {
        if (currentTimeStringField == null) return true;
        try {
            Object val = currentTimeStringField.get(cell);
            return val instanceof CharSequence && ((CharSequence) val).length() > 0;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static int readTimeWidth(Object cell) {
        try {
            if (timeWidthField != null) {
                return timeWidthField.getInt(cell);
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static CachedMediaInfo resolveMediaInfo(Object msgObj) {
        try {
            ensureMessageObjectReflection(msgObj);
            Object owner = messageOwnerField != null ? messageOwnerField.get(msgObj) : null;
            if (owner == null) return NONE;

            ensureOwnerReflection(owner);

            Object media = ownerMediaField != null ? ownerMediaField.get(owner) : null;
            if (media == null) return NONE;

            String mediaName = media.getClass().getSimpleName();
            if (mediaName.contains("Empty")
                    || mediaName.contains("WebPage")
                    || mediaName.contains("Geo")
                    || mediaName.contains("Venue")
                    || mediaName.contains("Contact")
                    || mediaName.contains("Poll")
                    || mediaName.contains("Dice")
                    || mediaName.contains("Game")
                    || mediaName.contains("Invoice")
                    || mediaName.contains("Story")
                    || mediaName.contains("Giveaway")
                    || mediaName.contains("Unsupported")) {
                return NONE;
            }

            Object photo = readNamedObjectField(media, "photo");
            if (photo != null && !photo.getClass().getSimpleName().contains("Empty")) {
                long size = extractPhotoSize(photo, owner);
                if (size > 0) {
                    return new CachedMediaInfo(formatFileSize(size), KIND_PHOTO, false);
                }
            }

            Object document = readNamedObjectField(media, "document");
            if (document != null && !document.getClass().getSimpleName().contains("Empty")) {
                return resolveDocumentInfo(msgObj, owner, document);
            }
        } catch (Throwable ignored) {
        }
        return NONE;
    }

    private static long extractPhotoSize(Object photo, Object owner) {
        long bestArea = -1L;
        Object bestPs = null;

        Object sizesObj = readNamedObjectField(photo, "sizes");
        if (sizesObj instanceof ArrayList<?>) {
            ArrayList<?> sizes = (ArrayList<?>) sizesObj;
            for (Object ps : sizes) {
                if (ps == null) continue;
                String sn = ps.getClass().getSimpleName();
                if (sn.contains("Empty") || sn.contains("Stripped")) continue;
                int w = readIntField(ps, "w", 0);
                int h = readIntField(ps, "h", 0);
                long area = (long) w * h;
                if (bestPs == null || area > bestArea) {
                    bestArea = area;
                    bestPs = ps;
                }
            }
        }

        if (bestPs != null) {
            int size = readIntField(bestPs, "size", 0);
            if (size > 0) return size;

            Object progSizes = readNamedObjectField(bestPs, "sizes");
            if (progSizes instanceof ArrayList<?>) {
                ArrayList<?> list = (ArrayList<?>) progSizes;
                for (int i = list.size() - 1; i >= 0; i--) {
                    Object item = list.get(i);
                    if (item instanceof Number) {
                        long v = ((Number) item).longValue();
                        if (v > 0) return v;
                    }
                }
            }

            Object cachedBytes = readNamedObjectField(bestPs, "bytes");
            if (cachedBytes instanceof byte[] && ((byte[]) cachedBytes).length > 0) {
                return ((byte[]) cachedBytes).length;
            }
        }

        return readAttachFileSize(owner, null);
    }

    private static CachedMediaInfo resolveDocumentInfo(Object msgObj, Object owner, Object document) {
        String mimeType = readStringField(document, "mime_type");
        boolean isSticker = "application/x-tgsticker".equals(mimeType);
        boolean isCustomEmoji = false;
        boolean isAudioMime = mimeType != null && mimeType.startsWith("audio/");

        boolean isRoundVideo = false;
        boolean isAudioAttr = false;
        boolean isVoiceAttr = false;
        boolean isVideo = false;
        boolean isGif = false;
        Object attrsObj = readNamedObjectField(document, "attributes");
        if (attrsObj instanceof ArrayList<?>) {
            ArrayList<?> attrs = (ArrayList<?>) attrsObj;
            for (Object attr : attrs) {
                if (attr == null) continue;
                String an = attr.getClass().getSimpleName();
                if (an.contains("CustomEmoji")) {
                    isCustomEmoji = true;
                    break;
                }
                if (an.contains("Sticker")) {
                    isSticker = true;
                }
                if (an.contains("Audio")) {
                    isAudioAttr = true;
                    if (readBooleanField(attr, "voice", false)) {
                        isVoiceAttr = true;
                    }
                }
                if (an.contains("Video")) {
                    if (readBooleanField(attr, "round_message", false)) {
                        isRoundVideo = true;
                    } else {
                        isVideo = true;
                    }
                }
                if (an.contains("Animated")) {
                    isGif = true;
                }
            }
        }

        if (isCustomEmoji) return NONE;
        if (!isSticker && !isVideo && !isGif && !isRoundVideo && mimeType != null && mimeType.startsWith("video/")) {
            isVideo = true;
        }

        boolean msgIsVoice = callBoolMethod(msgIsVoiceMethod, msgObj);
        boolean msgIsMusic = callBoolMethod(msgIsMusicMethod, msgObj);
        int kind = MediaFileSizeConfig.classifyDocumentKind(
                isSticker, isRoundVideo, isAudioAttr, isVoiceAttr, isGif, isVideo, isAudioMime, msgIsVoice, msgIsMusic);
        if (kind == MediaFileSizeConfig.KIND_NONE) return NONE;

        Object thumbsObj = readNamedObjectField(document, "thumbs");
        boolean hasThumb = (thumbsObj instanceof ArrayList<?> && !((ArrayList<?>) thumbsObj).isEmpty())
                || isVideo || isGif;

        long size = extractDocumentSizeBytes(msgObj, owner, document);
        if (size <= 0L) return NONE;

        return new CachedMediaInfo(MediaFileSizeConfig.formatFileSize(size), kind, hasThumb);
    }

    private static boolean callBoolMethod(Method m, Object target) {
        if (m == null || target == null) return false;
        try {
            Object res = m.invoke(target);
            return res instanceof Boolean && (Boolean) res;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void patchPlayingDuration(Object cell, MediaFileSizeConfig.Config cfg) throws Throwable {
        ensureCellReflection(cell);
        if (durationLayoutField == null) return;

        StaticLayout currentLayout = (StaticLayout) durationLayoutField.get(cell);
        if (currentLayout == null) return;
        CharSequence rawCs = currentLayout.getText();
        if (rawCs == null || rawCs.length() == 0) return;

        Object msgObj = readMessageObject(cell);
        if (msgObj == null) return;
        CachedMediaInfo info = getOrResolveMediaInfo(msgObj);
        if (!MediaFileSizeConfig.isInlineDurationKind(info.kind)) return;

        DurationPatch prevPatch;
        synchronized (PATCHED_DURATIONS) {
            prevPatch = PATCHED_DURATIONS.get(currentLayout);
        }

        String baseText;
        StaticLayout originalLayout = null;
        if (prevPatch != null) {
            baseText = prevPatch.baseText;
            originalLayout = prevPatch.originalRef != null ? prevPatch.originalRef.get() : null;
        } else {
            if (!cfg.isKindEnabled(info.kind)) {
                return;
            }
            baseText = rawCs.toString();
            originalLayout = currentLayout;
        }

        String sizeLabel = cfg.isKindEnabled(info.kind) ? info.label : null;
        String targetText = (sizeLabel != null)
                ? MediaFileSizeConfig.formatDurationWithSize(baseText, sizeLabel)
                : baseText;

        if (targetText.equals(rawCs.toString())) {
            return;
        }

        StaticLayout newLayout;
        int newWidth;
        if (sizeLabel == null && originalLayout != null && baseText.equals(originalLayout.getText().toString())) {
            newLayout = originalLayout;
            newWidth = originalLayout.getWidth();
        } else {
            TextPaint paint = currentLayout.getPaint();
            if (paint == null) return;
            float measured = Math.max(paint.measureText(targetText), StaticLayout.getDesiredWidth(targetText, paint));
            newWidth = Math.max(1, (int) Math.ceil(measured) + 1);
            newLayout = createSingleLineLayout(targetText, paint, newWidth, currentLayout);
            if (!baseText.equals(targetText)) {
                synchronized (PATCHED_DURATIONS) {
                    PATCHED_DURATIONS.put(newLayout, new DurationPatch(baseText, originalLayout));
                }
            }
        }

        durationLayoutField.set(cell, newLayout);
        if (timeWidthAudioField != null
                && (info.kind == MediaFileSizeConfig.KIND_VOICE
                || info.kind == MediaFileSizeConfig.KIND_ROUND_VIDEO)) {
            timeWidthAudioField.setInt(cell, newWidth);
        }
    }

    private static StaticLayout createSingleLineLayout(
            String text, TextPaint paint, int width, StaticLayout template) {
        Layout.Alignment align = template != null ? template.getAlignment() : Layout.Alignment.ALIGN_NORMAL;
        float mult = template != null ? template.getSpacingMultiplier() : 1.0f;
        float add = template != null ? template.getSpacingAdd() : 0.0f;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                    .setAlignment(align)
                    .setLineSpacing(add, mult)
                    .setIncludePad(false)
                    .build();
        }
        return new StaticLayout(text, paint, width, align, mult, add, false);
    }

    private static long extractDocumentSizeBytes(Object msgObj, Object owner, Object document) {
        long size = 0L;
        if (msgGetSizeMethod != null) {
            try {
                Object res = msgGetSizeMethod.invoke(msgObj);
                if (res instanceof Number) {
                    size = ((Number) res).longValue();
                }
            } catch (Throwable ignored) {
            }
        }
        if (size <= 0L && document != null) {
            Object sizeVal = readNamedObjectField(document, "size");
            if (sizeVal instanceof Number) {
                size = ((Number) sizeVal).longValue();
            }
        }
        if (size <= 0L && owner != null) {
            size = readAttachFileSize(owner, document);
        }
        return size;
    }

    private static long readAttachFileSize(Object owner, Object document) {
        if (ownerAttachPathField != null) {
            try {
                Object val = ownerAttachPathField.get(owner);
                if (val instanceof String && !TextUtils.isEmpty((String) val)) {
                    File f = new File((String) val);
                    if (f.exists() && f.length() > 0) return f.length();
                }
            } catch (Throwable ignored) {
            }
        }
        if (document != null) {
            String localPath = readStringField(document, "localPath");
            if (!TextUtils.isEmpty(localPath)) {
                File f = new File(localPath);
                if (f.exists() && f.length() > 0) return f.length();
            }
        }
        return 0L;
    }

    private static Object readNamedObjectField(Object target, String name) {
        if (target == null) return null;
        try {
            Field f = ReflectHelper.findFieldIfExists(target.getClass(), name);
            return f != null ? f.get(target) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int readIntField(Object target, String name, int defVal) {
        Object val = readNamedObjectField(target, name);
        return val instanceof Number ? ((Number) val).intValue() : defVal;
    }

    private static boolean readBooleanField(Object target, String name, boolean defVal) {
        Object val = readNamedObjectField(target, name);
        return val instanceof Boolean ? (Boolean) val : defVal;
    }

    private static String readStringField(Object target, String name) {
        Object val = readNamedObjectField(target, name);
        return val instanceof String ? (String) val : null;
    }

    static String formatFileSize(long bytes) {
        return MediaFileSizeConfig.formatFileSize(bytes);
    }
}
