package com.magiii.televipnext.features.messages;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import com.magiii.televipnext.hooks.MessageBubblePipeline;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;

/**
 * Draws a subtle tinted fill and crisp inner border matching the active
 * Deleted Messages badge color directly onto {@code FLAG_DELETED} message bubbles
 * via {@link MessageBubblePipeline} across both light and dark themes.
 */
final class DeletedBubbleHighlighter {

    private static volatile boolean initialized = false;
    private static volatile Field cachedMessageOwnerField;
    private static volatile Field cachedMessageFlagsField;

    private static final Paint FILL_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint STROKE_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        FILL_PAINT.setStyle(Paint.Style.FILL);
        STROKE_PAINT.setStyle(Paint.Style.STROKE);
        STROKE_PAINT.setStrokeJoin(Paint.Join.ROUND);
        STROKE_PAINT.setStrokeCap(Paint.Cap.ROUND);
    }

    private DeletedBubbleHighlighter() {}

    static void init() {
        if (initialized) return;
        initialized = true;

        try {
            MessageBubblePipeline.registerBackgroundDecorator(new MessageBubblePipeline.BubbleBackgroundDecorator() {
                @Override
                public boolean shouldDecorate(View cell, Object messageObject) {
                    return DeletedMessagesConfig.isHighlightBubble() && isMessageDeleted(messageObject);
                }

                @Override
                public int getDecorationStateKey(View cell, Object messageObject) {
                    return shouldDecorate(cell, messageObject)
                            ? DeletedMessagesConfig.resolveActiveBadgeColor()
                            : 0;
                }

                @Override
                public void onBubbleBackgroundDrawn(MessageBubblePipeline.BubbleSurface surface) {
                    drawDeletedHighlight(surface);
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void drawDeletedHighlight(MessageBubblePipeline.BubbleSurface surface) {
        if (surface == null || surface.cell == null || surface.canvas == null || surface.path == null) {
            return;
        }
        Context ctx = surface.cell.getContext();
        Canvas canvas = surface.canvas;
        Path path = surface.path;

        int accent = DeletedMessagesConfig.resolveActiveBadgeColor();
        boolean light = surface.lightTheme;
        int r = Color.red(accent);
        int g = Color.green(accent);
        int bl = Color.blue(accent);

        FILL_PAINT.setColor(Color.argb(light ? 0x1A : 0x26, r, g, bl));
        canvas.drawPath(path, FILL_PAINT);

        // Clipped double-width stroke yields a razor-sharp 1.2dp inner outline
        // hugging the exact rounded bubble corners and tail without outside bleed.
        STROKE_PAINT.setColor(Color.argb(light ? 0x62 : 0x7A, r, g, bl));
        STROKE_PAINT.setStrokeWidth(Math.max(2f, MessageBubblePipeline.dpf(ctx, 2.4f)));
        canvas.save();
        try {
            canvas.clipPath(path);
            canvas.drawPath(path, STROKE_PAINT);
        } finally {
            canvas.restore();
        }
    }

    private static boolean isMessageDeleted(Object msgObj) {
        if (msgObj == null) return false;
        try {
            Field ownerField = cachedMessageOwnerField;
            if (ownerField == null) {
                String ownerName = Obfuscate.getFieldName("MessageObject", "messageOwner");
                ownerField = ReflectHelper.findFieldIfExists(msgObj.getClass(), ownerName);
                if (ownerField != null) {
                    ownerField.setAccessible(true);
                    cachedMessageOwnerField = ownerField;
                }
            }
            if (ownerField == null) return false;
            Object rawMsg = ownerField.get(msgObj);
            if (rawMsg == null) return false;
            Field flagsField = cachedMessageFlagsField;
            if (flagsField == null || !flagsField.getDeclaringClass().isInstance(rawMsg)) {
                String flagsName = Obfuscate.getFieldName("TLRPC$Message", "flags");
                flagsField = ReflectHelper.findFieldIfExists(rawMsg.getClass(), flagsName);
                if (flagsField != null) {
                    flagsField.setAccessible(true);
                    cachedMessageFlagsField = flagsField;
                }
            }
            return flagsField != null && (flagsField.getInt(rawMsg) & ShowDeletedMessages.FLAG_DELETED) != 0;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
