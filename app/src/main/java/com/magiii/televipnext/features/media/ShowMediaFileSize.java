package com.magiii.televipnext.features.media;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Locale;
import java.util.WeakHashMap;

/**
 * Draws a compact file size pill on the bottom-left corner of photos, videos, GIFs,
 * and document thumbnails inside chat messages and grouped albums.
 */
public class ShowMediaFileSize {

    public static boolean loaded;

    private static final int KIND_PHOTO = 1;
    private static final int KIND_VIDEO = 2;
    private static final int KIND_GIF = 3;
    private static final int KIND_DOCUMENT = 4;

    private static final float MIN_MEDIA_SIDE_DP = 48f;
    private static final float COMPACT_WIDTH_DP = 96f;
    private static final float PILL_MARGIN_DP = 4f;
    private static final float TIME_PILL_GAP_DP = 4f;
    private static final float TIME_PILL_PADDING_DP = 14f;
    private static final float VIDEO_DURATION_OFFSET_DP = 23f;
    private static final float VIDEO_MIN_STACK_HEIGHT_DP = 56f;

    private static final CachedMediaInfo NONE = new CachedMediaInfo(null, 0, false);
    private static final WeakHashMap<Object, CachedMediaInfo> SIZE_CACHE = new WeakHashMap<>();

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

    private static Method getMessageObjectMethod;
    private static Field currentMessageObjectField;
    private static Field photoImageField;
    private static Field drawPhotoImageField;
    private static Field timeWidthField;
    private static Field mediaBackgroundField;
    private static Field drawTimeField;
    private static Field forceNotDrawTimeField;
    private static Field currentPositionField;
    private static Field positionLastField;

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

    private static Field ownerMediaField;
    private static Field ownerTtlField;
    private static Field ownerAttachPathField;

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
                    if (ConfigManager.showMediaFileSize == null
                            || !ConfigManager.showMediaFileSize.isEnable()) {
                        return;
                    }
                    Object cell = param.thisObject;
                    if (!(cell instanceof View) || param.args == null || param.args.length == 0
                            || !(param.args[0] instanceof Canvas)) {
                        return;
                    }
                    try {
                        drawBadge(cell, (Canvas) param.args[0]);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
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
            mediaBackgroundField = findFieldWithFallback(cellCls, "ChatMessageCell", "mediaBackground", "mediaBackground");
            drawTimeField = findFieldWithFallback(cellCls, "ChatMessageCell", "drawTime", "drawTime");
            forceNotDrawTimeField = findFieldWithFallback(cellCls, "ChatMessageCell", "forceNotDrawTime", "forceNotDrawTime");
            currentPositionField = findFieldWithFallback(cellCls, "ChatMessageCell", "currentPosition", "currentPosition");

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
            msgReflectionInitialized = true;
        }
    }

    private static void ensureOwnerReflection(Object owner) {
        if (ownerReflectionInitialized || owner == null) return;
        synchronized (ShowMediaFileSize.class) {
            if (ownerReflectionInitialized) return;
            Class<?> ownerCls = owner.getClass();
            ownerTtlField = findFieldWithFallback(ownerCls, "TLRPC$Message", "ttl", "ttl");
            ownerAttachPathField = findFieldWithFallback(ownerCls, "TLRPC$Message", "attachPath", "attachPath");
            ownerMediaField = findFieldWithFallback(ownerCls, "TLRPC$Message", "media", "media");
            if (ownerMediaField == null) {
                ownerMediaField = findInstanceFieldByTypeSimpleNameContains(ownerCls, "MessageMedia");
            }
            ownerReflectionInitialized = true;
        }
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

    private static void drawBadge(Object cell, Canvas canvas) throws Throwable {
        ensureCellReflection(cell);

        Object msgObj = readMessageObject(cell);
        if (msgObj == null) return;

        CachedMediaInfo info = getOrResolveMediaInfo(msgObj);
        if (info == NONE || info.label == null) return;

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

        boolean compact = imageW < COMPACT_WIDTH_DP * density;
        float textSize = (compact ? 9.5f : 10.5f) * density;
        float padH = (compact ? 4.5f : 5.5f) * density;
        float pillH = (compact ? 15f : 17f) * density;
        float margin = PILL_MARGIN_DP * density;

        TEXT_PAINT.setTextSize(textSize);
        float textW = TEXT_PAINT.measureText(info.label);
        float pillW = textW + padH * 2f;

        if (pillW + margin * 2f > imageW) {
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

        float top = resolveBadgeTop(cell, info, imageY, imageW, imageH, pillW, pillH, margin, density);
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
            Object cell, CachedMediaInfo info,
            float imageY, float imageW, float imageH,
            float pillW, float pillH, float margin, float density) {
        float top = imageY + imageH - margin - pillH;
        if (info.kind == KIND_DOCUMENT || !isTimeDrawnOnPhoto(cell)) {
            return top;
        }
        int timeW = readTimeWidth(cell);
        float neededWidth = margin + pillW + TIME_PILL_GAP_DP * density
                + timeW + TIME_PILL_PADDING_DP * density + margin;
        if (timeW <= 0 || neededWidth <= imageW) {
            return top;
        }
        if (info.kind == KIND_VIDEO) {
            return imageH >= VIDEO_MIN_STACK_HEIGHT_DP * density
                    ? imageY + VIDEO_DURATION_OFFSET_DP * density
                    : Float.NaN;
        }
        return imageY + margin;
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

    private static boolean isTimeDrawnOnPhoto(Object cell) {
        try {
            if (mediaBackgroundField == null || !mediaBackgroundField.getBoolean(cell)) {
                return false;
            }
            if (drawTimeField != null && forceNotDrawTimeField != null) {
                if (drawTimeField.getBoolean(cell) && !forceNotDrawTimeField.getBoolean(cell)) {
                    return true;
                }
            }
            if (currentPositionField != null) {
                Object pos = currentPositionField.get(cell);
                if (pos != null) {
                    if (positionLastField == null) {
                        positionLastField = ReflectHelper.findFieldIfExists(pos.getClass(), "last");
                    }
                    if (positionLastField != null && positionLastField.getBoolean(pos)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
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
            if (ownerTtlField != null && ownerTtlField.getInt(owner) > 0) {
                return NONE;
            }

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
        if ("application/x-tgsticker".equals(mimeType)
                || (mimeType != null && mimeType.startsWith("audio/"))) {
            return NONE;
        }

        boolean isVideo = false;
        boolean isGif = false;
        Object attrsObj = readNamedObjectField(document, "attributes");
        if (attrsObj instanceof ArrayList<?>) {
            ArrayList<?> attrs = (ArrayList<?>) attrsObj;
            for (Object attr : attrs) {
                if (attr == null) continue;
                String an = attr.getClass().getSimpleName();
                if (an.contains("Sticker") || an.contains("CustomEmoji") || an.contains("Audio")) {
                    return NONE;
                }
                if (an.contains("Video")) {
                    if (readBooleanField(attr, "round_message", false)) {
                        return NONE;
                    }
                    isVideo = true;
                }
                if (an.contains("Animated")) {
                    isGif = true;
                }
            }
        }

        if (!isVideo && !isGif && mimeType != null && mimeType.startsWith("video/")) {
            isVideo = true;
        }

        Object thumbsObj = readNamedObjectField(document, "thumbs");
        boolean hasThumb = (thumbsObj instanceof ArrayList<?> && !((ArrayList<?>) thumbsObj).isEmpty())
                || isVideo || isGif;

        int kind = isGif ? KIND_GIF : (isVideo ? KIND_VIDEO : KIND_DOCUMENT);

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
        if (size <= 0L) {
            Object sizeVal = readNamedObjectField(document, "size");
            if (sizeVal instanceof Number) {
                size = ((Number) sizeVal).longValue();
            }
        }
        if (size <= 0L) {
            size = readAttachFileSize(owner, document);
        }
        if (size <= 0L) return NONE;

        return new CachedMediaInfo(formatFileSize(size), kind, hasThumb);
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
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}
