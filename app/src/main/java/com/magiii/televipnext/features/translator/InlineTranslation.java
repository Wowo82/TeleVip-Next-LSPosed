package com.magiii.televipnext.features.translator;

import android.os.Handler;
import android.os.Looper;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.hooks.MessageBubblePipeline;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Paints a finished translation straight into a message bubble, so the client never opens its
 * translate panel.
 *
 * <p>Every name in this client is renamed by R8 and the panel is not even {@code TranslateAlert2},
 * so nothing here is looked up by an obfuscated name. The translation is attached the way the client
 * attaches it itself:
 *
 * <ul>
 *   <li>{@code messageOwner} — the single field whose type is {@code TLRPC$Message};
 *   <li>{@code translatedText} — the {@code TL_textWithEntities} field on {@code TLRPC.Message};
 *   <li>the language tag — the {@code String} field declared next to it;
 *   <li>the text sink — the client's own {@code applyNewText(CharSequence)}, matched by signature.
 * </ul>
 *
 * <p>Writing the text into the model is only half of it. {@code ChatMessageCell} draws the text from
 * {@code MessageObject.textLayoutBlocks}, so the translation shows up immediately — but the bubble
 * keeps the width and height it measured for the source string, which is what clipped long Chinese
 * lines at the bubble edge and let tall bubbles draw over their neighbour. The bubble is re-measured
 * here the way the client does it itself: unbind the object the cell last bound, replay that bind
 * (which then takes the "message changed" path), and let the list refresh the row.
 */
public final class InlineTranslation {

    static final String CLS_TRANSLATE_ALERT2 = "org.telegram.ui.Components.TranslateAlert2";
    static final String CLS_BASE_FRAGMENT = "org.telegram.ui.ActionBar.BaseFragment";

    /** Message cells bind a few dozen bubbles; older entries are dropped. */
    private static final int MAX_CACHE = 240;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final Map<String, String> OVERRIDES = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_CACHE;
                }
            });

    private static final Map<String, WeakReference<Object>> MESSAGES = Collections.synchronizedMap(
            new LinkedHashMap<String, WeakReference<Object>>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, WeakReference<Object>> eldest) {
                    return size() > MAX_CACHE;
                }
            });

    private static final Map<String, WeakReference<View>> CELLS = Collections.synchronizedMap(
            new LinkedHashMap<String, WeakReference<View>>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, WeakReference<View>> eldest) {
                    return size() > MAX_CACHE;
                }
            });

    /** Source string of every override, so a view is only rewritten when it still shows it. */
    private static final Map<String, String> SOURCES = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_CACHE;
                }
            });

    /** Entity lists dropped before painting, so leaving the chat can restore the source message. */
    private static final Map<String, Object> ENTITIES = Collections.synchronizedMap(
            new LinkedHashMap<String, Object>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Object> eldest) {
                    return size() > MAX_CACHE;
                }
            });

    private static volatile boolean probed;
    private static volatile boolean ready;
    private static volatile String probeNote = "";
    private static volatile Field ownerField;
    private static volatile Method applyTextMethod;
    private static volatile Class<?> textWithEntitiesCls;
    private static volatile Constructor<?> textWithEntitiesCtor;
    private static volatile Field tweTextField;
    private static volatile Field tweEntitiesField;
    private static volatile Field translatedTextField;
    private static volatile Field translatedLangField;
    private static volatile Field textWidthField;
    private static volatile Field forceUpdateField;
    private static volatile Field msgIdField;
    private static volatile Field peerField;
    private static volatile Field peerUserIdField;
    private static volatile Field peerChatIdField;
    private static volatile Field peerChannelIdField;
    private static volatile List<Field> textFields = Collections.emptyList();
    private static volatile Field captionField;
    private static volatile Field captionBlocksField;
    private static volatile boolean captionShapeLogged;
    private static volatile boolean captionMissingLogged;
    private static volatile boolean unsupportedLogged;

    private InlineTranslation() {}

    /** True when the user asked for in-bubble output and this client can actually paint it. */
    static boolean isEnabled() {
        if (!TranslatorConfig.isInlineEnabled()) return false;
        probe();
        if (ready) return true;
        if (!unsupportedLogged) {
            unsupportedLogged = true;
            Logger.w("Inline: this client cannot paint bubbles (" + probeNote
                    + "), the panel is kept");
        }
        return false;
    }

    // ---------------------------------------------------------------------
    // Capability probe (signature based, no obfuscated names required)
    // ---------------------------------------------------------------------

    private static void probe() {
        if (probed) return;
        synchronized (InlineTranslation.class) {
            if (probed) return;
            probed = true;
            StringBuilder note = new StringBuilder();
            try {
                Class<?> moCls = ClassLoad.getClass(
                        ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
                Class<?> msgCls = ClassLoad.getClass(ClassNames.MESSAGE, Utils.classLoader, false);
                if (moCls == null) {
                    note.append("MessageObject missing");
                } else {
                    ownerField = findOwnerField(moCls, note);
                    applyTextMethod = findApplyText(moCls, note);
                    textFields = findTextFields(moCls);
                    textWidthField = ReflectHelper.findFieldIfExists(moCls, "textWidth");
                    if (textWidthField != null) textWidthField.setAccessible(true);
                    forceUpdateField = resolveForceUpdate(moCls, note);
                    if (msgCls != null) resolveMessageIds(msgCls);
                    if (msgCls != null) resolveTranslatedText(msgCls, note);
                    note.append("textFields=").append(textFields.size());
                }
            } catch (Throwable t) {
                note.append("probe failed: ").append(t);
            }
            probeNote = note.toString();
            ready = ownerField != null && applyTextMethod != null;
            Logger.w("Inline: render probe ready=" + ready + " (" + probeNote + ")");
        }
    }

    /** The field holding {@code TLRPC.Message}; the mapping usually knows it already. */
    private static Field findOwnerField(Class<?> moCls, StringBuilder note) {
        String mapped = Obfuscate.getFieldName("MessageObject", "messageOwner");
        Field f = ReflectHelper.findFieldIfExists(moCls, mapped);
        if (f == null && !"messageOwner".equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(moCls, "messageOwner");
        }
        if (f != null) {
            note.append("owner=").append(f.getName()).append("; ");
            return f;
        }
        Class<?> msgCls = ClassLoad.getClass(ClassNames.MESSAGE, Utils.classLoader, false);
        if (msgCls != null) {
            for (Class<?> c = moCls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field cand : c.getDeclaredFields()) {
                    if (Modifier.isStatic(cand.getModifiers())) continue;
                    if (cand.getType() != msgCls) continue;
                    cand.setAccessible(true);
                    note.append("owner=").append(cand.getName()).append("(type); ");
                    return cand;
                }
            }
        }
        note.append("owner missing; ");
        return null;
    }

    /** The client's own "this message changed, rebuild the bubble" flag. */
    private static Field resolveForceUpdate(Class<?> moCls, StringBuilder note) {
        String mapped = Obfuscate.getFieldName("MessageObject", "forceUpdate");
        Field f = ReflectHelper.findFieldIfExists(moCls, mapped);
        if (f == null && !"forceUpdate".equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(moCls, "forceUpdate");
        }
        if (f != null && f.getType() == boolean.class && !Modifier.isStatic(f.getModifiers())) {
            f.setAccessible(true);
            note.append("forceUpdate=").append(f.getName()).append("; ");
            return f;
        }
        note.append("forceUpdate missing; ");
        return null;
    }

    /** The client's own {@code applyNewText(CharSequence)}: rebuilds text, layout and type. */
    private static Method findApplyText(Class<?> moCls, StringBuilder note) {
        String mapped = Obfuscate.getMethodName("MessageObject", "applyNewText");
        for (String name : new String[]{mapped, "applyNewText"}) {
            Method m = ReflectHelper.findMethodInHierarchy(moCls, name, CharSequence.class);
            if (m != null && m.getReturnType() == void.class) {
                note.append("sink=").append(m.getName()).append("/name; ");
                return m;
            }
        }
        for (Method m : moCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers())) continue;
            if (m.getReturnType() != void.class || m.getParameterTypes().length != 1) continue;
            if (m.getParameterTypes()[0] != CharSequence.class) continue;
            m.setAccessible(true);
            note.append("sink=").append(m.getName()).append("/sig; ");
            return m;
        }
        note.append("sink missing; ");
        return null;
    }

    /**
     * Locates {@code TLRPC.Message#translatedText}. The client keeps TLRPC field names (the report
     * printed {@code summaryText}), so the name is used first and the type only as a fallback —
     * writing the wrong {@code TL_textWithEntities} field would corrupt chat summaries.
     */
    private static void resolveTranslatedText(Class<?> msgCls, StringBuilder note) {
        Field byName = null;
        Field byType = null;
        for (Field f : msgCls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (!f.getType().getName().endsWith("TL_textWithEntities")) continue;
            String n = f.getName();
            if ("translatedText".equals(n)) {
                byName = f;
                break;
            }
            if (byType == null && n.toLowerCase(java.util.Locale.ROOT).contains("translat")
                    && !n.toLowerCase(java.util.Locale.ROOT).contains("summary")
                    && !n.toLowerCase(java.util.Locale.ROOT).contains("voice")) {
                byType = f;
            }
        }
        translatedTextField = byName != null ? byName : byType;
        if (translatedTextField == null) {
            note.append("translatedText missing; ");
            return;
        }
        translatedTextField.setAccessible(true);
        textWithEntitiesCls = translatedTextField.getType();

        // Only write the language tag when its name survived; guessing would overwrite a random
        // String on the message.
        for (Field f : msgCls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (f.getType() != String.class) continue;
            if ("translatedToLanguage".equals(f.getName())
                    || f.getName().toLowerCase(java.util.Locale.ROOT).contains("translatedto")) {
                translatedLangField = f;
                f.setAccessible(true);
                break;
            }
        }

        try {
            textWithEntitiesCtor = textWithEntitiesCls.getDeclaredConstructor();
            textWithEntitiesCtor.setAccessible(true);
        } catch (Throwable ignored) {
        }
        for (Field f : textWithEntitiesCls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            if (f.getType() == String.class && tweTextField == null) {
                tweTextField = f;
            } else if (List.class.isAssignableFrom(f.getType()) && tweEntitiesField == null) {
                tweEntitiesField = f;
            }
        }
        note.append("translatedText=").append(translatedTextField.getName())
                .append(byName != null ? "" : "(byType)")
                .append("(lang=").append(translatedLangField != null
                        ? translatedLangField.getName() : "?").append("); ");
    }

    /** Message id and peer, so a cached translation can be found from a bare MessageObject. */
    private static void resolveMessageIds(Class<?> msgCls) {
        try {
            msgIdField = msgCls.getDeclaredField("id");
            msgIdField.setAccessible(true);
        } catch (Throwable ignored) {
        }
        try {
            peerField = msgCls.getDeclaredField("peer_id");
            peerField.setAccessible(true);
            Class<?> pc = peerField.getType();
            peerUserIdField = fieldOrNull(pc, "user_id");
            peerChatIdField = fieldOrNull(pc, "chat_id");
            peerChannelIdField = fieldOrNull(pc, "channel_id");
        } catch (Throwable ignored) {
        }
    }

    private static Field fieldOrNull(Class<?> cls, String name) {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long dialogIdOf(Object peer) {
        if (peer == null) return 0L;
        try {
            if (peerChannelIdField != null) {
                long c = peerChannelIdField.getLong(peer);
                if (c != 0L) return -Math.abs(c);
            }
            if (peerChatIdField != null) {
                long g = peerChatIdField.getLong(peer);
                if (g != 0L) return -Math.abs(g);
            }
            if (peerUserIdField != null) {
                long u = peerUserIdField.getLong(peer);
                if (u != 0L) return Math.abs(u);
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    /** The client's text sink, exposed so the caller can keep replayed text translated. */
    static Method applyTextSink() {
        probe();
        return applyTextMethod;
    }

    /** The {@code TLRPC.Message} behind a {@code MessageObject}; null when it cannot be read. */
    static Object messageOf(Object messageObject) {
        probe();
        if (messageObject == null || ownerField == null) return null;
        try {
            return ownerField.get(messageObject);
        } catch (Throwable t) {
            return null;
        }
    }

    /** The translation cached for this message, or null. Used by the text-sink hook. */
    static String displayFor(Object messageObject) {
        if (messageObject == null || ownerField == null) return null;
        if (msgIdField == null || peerField == null) return null;
        try {
            Object message = ownerField.get(messageObject);
            if (message == null) return null;
            int id = msgIdField.getInt(message);
            long dialogId = dialogIdOf(peerField.get(message));
            if (id == 0 || dialogId == 0L) return null;
            return OVERRIDES.get(key(dialogId, id));
        } catch (Throwable t) {
            return null;
        }
    }

    /** Every non-static {@code CharSequence} field: the message text lives in one of them. */
    private static List<Field> findTextFields(Class<?> moCls) {
        List<Field> out = new ArrayList<>();
        for (Class<?> c = moCls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!CharSequence.class.isAssignableFrom(f.getType())) continue;
                f.setAccessible(true);
                out.add(f);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------------
    // Captions: photos, videos and documents draw their text from a second layout
    // ---------------------------------------------------------------------

    /**
     * Rewrites the caption of a media bubble.
     *
     * <p>A photo or a video has no text bubble: {@code ChatMessageCell} lays the caption out in its
     * own {@code MessageObject.TextLayoutBlocks} built from {@code MessageObject.caption}, and
     * {@code applyNewText} only fills {@code messageText}, which nothing draws for those types. That
     * is why a translated photo kept its original caption — the model was translated, the layout was
     * not.
     *
     * <p>The field is resolved from the cell itself: the caption instance the cell laid out is the
     * exact object held by {@code MessageObject.caption}, so identity is enough and no obfuscated
     * name has to be guessed. Text bubbles have no caption layout, so they never enter here.
     *
     * @return true when a caption was found and rewritten
     */
    private static boolean paintCaption(Object messageObject, View cell, String displayText) {
        Field field = captionFieldOf(messageObject, cell, displayText);
        if (field == null) return false;
        try {
            Object current = field.get(messageObject);
            if (!(current instanceof CharSequence) || ((CharSequence) current).length() == 0) {
                return false;
            }
            if (displayText.contentEquals((CharSequence) current)) return true;
            // The client parses the caption as a Spannable (links, emoji, spoilers); handing it a
            // plain String would make those downcasts throw later, so keep the shape it expects.
            Object write = current instanceof android.text.Spanned
                    ? new android.text.SpannableStringBuilder(displayText)
                    : displayText;
            field.set(messageObject, write);
            Logger.w("Inline: caption repainted (len=" + displayText.length() + ")");
            return true;
        } catch (Throwable t) {
            Logger.w("Inline: could not repaint the caption: " + t);
            return false;
        }
    }

    /** The {@code MessageObject.caption} field, found once and then reused for every bubble. */
    private static Field captionFieldOf(Object messageObject, View cell, String displayText) {
        Field cached = captionField;
        if (cached != null) return cached;
        if (messageObject == null) return null;
        Class<?> moCls = messageObject.getClass();

        Field named = fieldOrNull(moCls, "caption");
        if (named != null && CharSequence.class.isAssignableFrom(named.getType())) {
            captionField = named;
            return named;
        }

        CharSequence laidOut = captionTextOf(cell, messageObject);
        if (laidOut == null) {
            Field spanned = captionFieldBySpans(messageObject, displayText);
            if (spanned != null) {
                captionField = spanned;
                Logger.w("Inline: caption field resolved by spans (" + spanned.getName() + ")");
                return spanned;
            }
            if (!captionMissingLogged) {
                captionMissingLogged = true;
                Logger.w("Inline: no caption text on this bubble (cell="
                        + (cell == null ? "none" : cell.getClass().getSimpleName())
                        + ", " + describeCaptionFields(messageObject, displayText) + ")");
            }
            return null;
        }
        String laidOutText = laidOut.toString();
        // The text sink already wrote the translation into messageText; that field must not be
        // mistaken for the caption when both still carry the same source string.
        Field sinkField = fieldHolding(messageObject, displayText);
        Field loose = null;
        for (Field f : textFields) {
            try {
                Object value = f.get(messageObject);
                if (!(value instanceof CharSequence)) continue;
                CharSequence text = (CharSequence) value;
                if (text == laidOut) {
                    if (f == sinkField) continue;
                    captionField = f;
                    Logger.w("Inline: caption field resolved (" + f.getName() + ")");
                    return f;
                }
                // The client may have regenerated the caption since the layout was measured; the
                // content still tells which field the bubble is drawing.
                if (loose == null && f != sinkField && text.length() > 0
                        && laidOutText.contentEquals(text)
                        && !displayText.contentEquals(text)) {
                    loose = f;
                }
            } catch (Throwable ignored) {
            }
        }
        if (loose != null) {
            captionField = loose;
            Logger.w("Inline: caption field resolved by text (" + loose.getName() + ")");
            return loose;
        }
        if (!captionMissingLogged) {
            captionMissingLogged = true;
            Logger.w("Inline: the caption layout does not match any message field,"
                    + " media text stays as is");
        }
        return null;
    }

    /**
     * Last resort for media bubbles: the caption is the one string the client keeps as a
     * {@code Spanned} (it runs emoji replacement over it), while the text sink leaves
     * {@code messageText} as a plain String. Only tried when the message really has media.
     */
    private static Field captionFieldBySpans(Object messageObject, String displayText) {
        if (!hasMedia(messageObject)) return null;
        Field sinkField = fieldHolding(messageObject, displayText);
        for (Field f : textFields) {
            if (f == sinkField) continue;
            try {
                Object v = f.get(messageObject);
                if (!(v instanceof android.text.Spanned)) continue;
                if (((CharSequence) v).length() == 0) continue;
                if (displayText.contentEquals((CharSequence) v)) continue;
                return f;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** True when the message carries a photo, video or document. */
    private static boolean hasMedia(Object messageObject) {
        if (messageObject == null || ownerField == null) return false;
        try {
            Object message = ownerField.get(messageObject);
            if (message == null) return false;
            Field media = fieldOrNull(message.getClass(), "media");
            return media != null && media.get(message) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Diagnostics: the non-empty strings the message still carries besides the translation. */    private static String describeCaptionFields(Object messageObject, String displayText) {
        StringBuilder sb = new StringBuilder("media fields: ");
        int n = 0;
        for (Field f : textFields) {
            try {
                Object v = f.get(messageObject);
                if (!(v instanceof CharSequence) || ((CharSequence) v).length() == 0) continue;
                if (displayText.contentEquals((CharSequence) v)) continue;
                if (n > 0) sb.append(" | ");
                sb.append(f.getName()).append('(').append(((CharSequence) v).length())
                        .append(',').append(v.getClass().getSimpleName()).append(')');
                n++;
                if (n >= 6) break;
            } catch (Throwable ignored) {
            }
        }
        if (n == 0) sb.append("none");
        return sb.toString();
    }

    /** The {@code CharSequence} the cell's caption layout was built from, or null for text bubbles. */
    private static CharSequence captionTextOf(View cell, Object messageObject) {
        if (cell == null) return null;
        Field preferred = captionBlocksField;
        if (preferred != null) {
            CharSequence text = blocksText(preferred, cell);
            if (text != null) return text;
        }
        for (Class<?> c = cell.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!f.getType().getName().endsWith("TextLayoutBlocks")) continue;
                CharSequence text = blocksText(f, cell);
                if (text != null) {
                    captionBlocksField = f;
                    return text;
                }
            }
        }
        // The shipped client renames MessageObject$TextLayoutBlocks, so in the APK the type check
        // above never matches and this is the only path that finds the caption layout at all.
        CharSequence shaped = layoutTextByShape(cell, messageObject);
        if (shaped != null) {
            if (!captionShapeLogged) {
                captionShapeLogged = true;
                Logger.w("Inline: caption layout found by shape (len=" + shaped.length() + ")");
            }
            return shaped;
        }
        if (!captionShapeLogged) {
            captionShapeLogged = true;
            Logger.w("Inline: no caption layout shape on the cell (" + describeCellShapes(cell) + ")");
        }
        return null;
    }

    /** Diagnostics: the objects on the cell that hold a non-empty string. */
    private static String describeCellShapes(View cell) {
        if (cell == null) return "cell=none";
        StringBuilder sb = new StringBuilder("cell=").append(cell.getClass().getSimpleName());
        int n = 0;
        for (Class<?> c = cell.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType().isPrimitive() || f.getType().isArray()) continue;
                if (CharSequence.class.isAssignableFrom(f.getType())) continue;
                Object value;
                try {
                    f.setAccessible(true);
                    value = f.get(cell);
                } catch (Throwable ignored) {
                    continue;
                }
                if (value == null || value == cell) continue;
                for (Class<?> vc = value.getClass(); vc != null && vc != Object.class; vc = vc.getSuperclass()) {
                    for (Field vf : vc.getDeclaredFields()) {
                        if (Modifier.isStatic(vf.getModifiers())) continue;
                        if (!CharSequence.class.isAssignableFrom(vf.getType())) continue;
                        try {
                            vf.setAccessible(true);
                            Object t = vf.get(value);
                            if (!(t instanceof CharSequence) || ((CharSequence) t).length() == 0) continue;
                            sb.append(" | ").append(f.getName()).append("->").append(vc.getSimpleName())
                                    .append('.').append(vf.getName())
                                    .append('(').append(((CharSequence) t).length()).append(')');
                            if (++n >= 6) return sb.toString();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        }
        if (n == 0) sb.append(" | no string holders");
        return sb.toString();
    }

    /**
     * Finds the caption layout by its shape instead of its type.
     *
     * <p>{@code MessageObject$TextLayoutBlocks} is renamed in this build (the dex contains no such
     * class name), so a type check can never find it. What survives renaming is the data: the
     * layout stores the very {@code CharSequence} instance the message carries. Any field of the
     * cell whose value holds one of the message's own strings is therefore that layout.
     */
    private static CharSequence layoutTextByShape(Object holder, Object messageObject) {
        if (holder == null || messageObject == null) return null;
        for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> type = f.getType();
                if (type.isPrimitive() || type.isArray()) continue;
                if (CharSequence.class.isAssignableFrom(type)) continue;
                if (View.class.isAssignableFrom(type)) continue;
                if (android.content.Context.class.isAssignableFrom(type)) continue;
                Object value;
                try {
                    f.setAccessible(true);
                    value = f.get(holder);
                } catch (Throwable ignored) {
                    continue;
                }
                // The message object itself holds the same strings; it is never the layout.
                if (value == null || value == holder || value == messageObject) continue;
                CharSequence text = textHeldBy(value, messageObject);
                if (text != null) return text;
            }
        }
        return null;
    }

    /** The first non-empty {@code CharSequence} inside {@code value} that the message also holds. */
    private static CharSequence textHeldBy(Object value, Object messageObject) {
        if (value == null || value == messageObject) return null;
        for (Class<?> c = value.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!CharSequence.class.isAssignableFrom(f.getType())) continue;
                Object text;
                try {
                    f.setAccessible(true);
                    text = f.get(value);
                } catch (Throwable ignored) {
                    continue;
                }
                if (!(text instanceof CharSequence) || ((CharSequence) text).length() == 0) continue;
                if (isMessageText(messageObject, (CharSequence) text)) return (CharSequence) text;
            }
        }
        return null;
    }

    /**
     * True when {@code candidate} is one of the message's own strings. Identity is checked first:
     * the client hands the same instance to the layout, and a content match could pick up a
     * different field (messageText and caption often carry the same source string).
     */
    private static boolean isMessageText(Object messageObject, CharSequence candidate) {
        for (Field f : textFields) {
            try {
                if (f.get(messageObject) == candidate) return true;
            } catch (Throwable ignored) {
            }
        }
        String want = candidate.toString();
        for (Field f : textFields) {
            try {
                Object v = f.get(messageObject);
                if (v instanceof CharSequence && want.contentEquals((CharSequence) v)) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static CharSequence blocksText(Field field, View cell) {
        try {
            field.setAccessible(true);
            CharSequence text = textOfBlocks(field.get(cell));
            return text == null || text.length() == 0 ? null : text;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** {@code TextLayoutBlocks.text} — the string the layout was measured for. */
    private static CharSequence textOfBlocks(Object blocks) {
        if (blocks == null) return null;
        for (Field f : blocks.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (!CharSequence.class.isAssignableFrom(f.getType())) continue;
            try {
                f.setAccessible(true);
                Object value = f.get(blocks);
                if (value instanceof CharSequence) return (CharSequence) value;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** True when the bubble already shows {@code displayText}, in its text or in its caption. */
    private static boolean showsDisplay(Object messageObject, String displayText, View cell) {
        if (!holdsText(messageObject, displayText)) return false;
        Field field = captionFieldOf(messageObject, cell, displayText);
        if (field == null) return true;
        try {
            Object current = field.get(messageObject);
            if (!(current instanceof CharSequence)) return true;
            return displayText.contentEquals((CharSequence) current);
        } catch (Throwable ignored) {
            return true;
        }
    }

    // ---------------------------------------------------------------------
    // Bubble cache
    // ---------------------------------------------------------------------

    /** Remembers the client-side MessageObject and its cell, keyed by chat + message id. */
    static void onBound(long dialogId, int msgId, Object messageObject, View cell) {
        if (dialogId == 0L || msgId == 0 || messageObject == null) return;
        String key = key(dialogId, msgId);
        MESSAGES.put(key, new WeakReference<>(messageObject));
        if (cell != null) {
            synchronized (CELLS) {
                CELLS.put(key, new WeakReference<>(cell));
            }
        }
        if (!ready) return;
        String display = OVERRIDES.get(key);
        if (display == null) return;
        if (showsDisplay(messageObject, display, cell)) {
            // The cell is building itself from the model, which already carries the translation,
            // so its own layout pass measures the Chinese text. Rewriting the view here is what
            // used to break the wrapping: the text was set against a width the bubble had not
            // measured yet.
            return;
        }
        // The client reloaded this message from its database and dropped the translation.
        if (!applyOnMain(messageObject, display, null, cell)) return;
        if (cell == null) return;
        // This bind already measured the source text, so the bubble needs one more pass.
        MAIN.post(() -> relayout(cell, messageObject));
    }

    /**
     * Paints and re-measures a small batch of bubbles in a single main-thread pass.
     *
     * <p>Used when the client itself asked for a translation ({@code messages.translateText}): the
     * response we hand back is accepted but not always applied to the visible cell, and the sheet
     * that follows is cancelled by the interception, so nothing would repaint otherwise.
     */
    static void commitBatch(long dialogId, int[] ids, List<String> displays,
                            List<String> sources, String lang) {
        if (dialogId == 0L || ids == null || displays == null || ids.length == 0) return;
        final int total = Math.min(ids.length, displays.size());
        MAIN.post(() -> {
            int painted = 0;
            int measured = 0;
            for (int i = 0; i < total; i++) {
                String d = displays.get(i);
                if (d == null || d.trim().isEmpty()) continue;
                Object messageObject = lookup(dialogId, ids[i]);
                if (messageObject == null) continue;
                View cell = cellOf(dialogId, ids[i]);
                if (!showsDisplay(messageObject, d, cell)
                        && !applyOnMain(messageObject, d, lang, cell)) continue;
                String src = sources != null && i < sources.size() ? sources.get(i) : null;
                remember(dialogId, ids[i], d, src);
                painted++;
                if (cell == null) continue;
                // Hand the list its touch handling back before anything else: a cell that never
                // saw the cancel of the press that opened the popup keeps the list from scrolling.
                releaseTouches(cell, true);
                if (relayout(cell, messageObject)) measured++;
            }
            Logger.w("Inline: batch painted (" + painted + "/" + total + " bubbles, "
                    + measured + " re-measured)");
        });
    }

    static Object lookup(long dialogId, int msgId) {
        if (dialogId == 0L || msgId == 0) return null;
        WeakReference<Object> ref = MESSAGES.get(key(dialogId, msgId));
        return ref != null ? ref.get() : null;
    }

    private static View cellOf(long dialogId, int msgId) {
        if (dialogId == 0L || msgId == 0) return null;
        synchronized (CELLS) {
            WeakReference<View> ref = CELLS.get(key(dialogId, msgId));
            return ref != null ? ref.get() : null;
        }
    }

    /** The cell showing this MessageObject, resolved through the id it carries. */
    private static View cellFor(Object messageObject) {
        if (messageObject == null || ownerField == null || msgIdField == null || peerField == null) {
            return null;
        }
        try {
            Object message = ownerField.get(messageObject);
            if (message == null) return null;
            int id = msgIdField.getInt(message);
            long dialogId = dialogIdOf(peerField.get(message));
            return cellOf(dialogId, id);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------------
    // Re-measuring the bubble
    // ---------------------------------------------------------------------

    /**
     * Rebuilds the bubble so it is measured for the text it now shows.
     *
     * <p>{@code ChatMessageCell} keeps the object it last bound in a field and treats "the same
     * object again" as "nothing changed": it then skips the block that recomputes the text layout,
     * the bubble width and the bubble height, which is why a translation was drawn with the
     * geometry of the source string (clipped at the right edge, taller than its row).
     *
     * <p>Clearing that handle is exactly what the client does itself in
     * {@code ChatMessageCell#forceResetMessageObject()}. Replaying the bind afterwards takes the
     * "message changed" path, so the bubble measures the translation, and the row is refreshed so
     * the list places the following messages after it instead of on top of it.
     */
    private static boolean relayout(View cell, Object hint) {
        return relayout(cell, hint, 0);
    }

    private static boolean relayout(View cell, Object hint, int attempt) {
        if (cell == null) return false;
        final Object bound = hint != null ? hint : MessageBubblePipeline.getCellMessageObject(cell);
        if (bound == null) {
            Logger.w("Inline: cell holds no message object, nothing to re-measure");
            return false;
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> relayout(cell, bound, attempt));
            return true;
        }
        if (!cell.isAttachedToWindow()) {
            // The row is off screen; the cell measures the translation on its own next bind.
            Logger.w("Inline: cell is not attached, the bubble re-measures on its next bind");
            return false;
        }
        // The action popup owns the window while it is open. Re-binding the pressed cell at that
        // moment leaves the list unable to scroll: the cell asks its parent to stop intercepting
        // touches for the duration of the press, and that request is only released on the cancel
        // that the popup ended up swallowing. Wait for the popup to go away instead.
        if (attempt < 30 && !cell.hasWindowFocus()) {
            MAIN.postDelayed(() -> relayout(cell, bound, attempt + 1), 110L);
            return true;
        }
        // The client rebuilds a bubble only when the message looks changed:
        //   messageChanged = currentMessageObject != messageObject || messageObject.forceUpdate
        // Its own code raises forceUpdate before re-binding (ChatMessageCell clears it again),
        // so that is the first choice. Clearing the bind handle is the fallback for builds where
        // the field did not survive.
        boolean forced = false;
        Field detached = null;
        if (forceUpdateField != null) {
            try {
                forceUpdateField.setBoolean(bound, true);
                forced = true;
            } catch (Throwable ignored) {
            }
        }
        if (!forced) detached = detachBound(cell, bound);

        boolean rebound = MessageBubblePipeline.rebindCell(cell);
        if (!rebound) {
            if (detached != null) {
                try {
                    detached.set(cell, bound);
                } catch (Throwable ignored) {
                }
            }
            if (forced) {
                try {
                    forceUpdateField.setBoolean(bound, false);
                } catch (Throwable ignored) {
                }
            }
            Logger.w("Inline: no bind to replay, the bubble re-measures on its next bind");
            return false;
        }
        cell.requestLayout();
        // Order matters: the row is asked for its new height first, then the gesture hand-off is
        // released, so the list can be dragged again as soon as the bubble has been re-measured.
        refreshRow(cell);
        releaseTouches(cell, true);
        restoreVerticalScroll(cell);
        // The chat is only usable again once the menu's scrim is gone: while the activity still
        // holds a reference to the pressed cell, its dispatchTouchEvent answers false for every
        // event, so dragging, tapping and long-pressing all die silently.
        ChatScrim.lift(cell);
        MAIN.postDelayed(() -> releaseTouches(cell, false), 320L);
        // The popup that started the translation tears itself down around this moment, and some of
        // its cleanup paths skip the scroll unlock. Two late passes catch those.
        MAIN.postDelayed(() -> restoreVerticalScroll(cell), 400L);
        MAIN.postDelayed(() -> restoreVerticalScroll(cell), 1000L);
        MAIN.postDelayed(() -> ChatScrim.lift(cell), 400L);
        MAIN.postDelayed(() -> ChatScrim.lift(cell), 1000L);
        // Late enough to cover the menu's own 320 ms fade, early enough not to fight a new menu.
        MAIN.postDelayed(() -> ChatScrim.lift(cell), 2000L);
        // Reports the touch pipeline once the chat has settled, so a freeze that survives every
        // flag we know about can be traced to whatever the event actually lands on.
        MAIN.postDelayed(() -> ChatScrim.probe(cell), 1500L);
        MAIN.postDelayed(() -> ChatScrim.probe(cell), 3000L);
        Logger.w("Inline: bubble re-measured (forceUpdate=" + forced + ", cls="
                + cell.getClass().getName() + ")");
        return true;
    }

    /**
     * Gives the chat list its touch handling back.
     *
     * <p>{@code ChatMessageCell} calls {@code getParent().requestDisallowInterceptTouchEvent(true)}
     * while a press is in flight and releases it on the matching cancel. A popup that takes the
     * cancel away leaves the flag raised, and a list that is not allowed to intercept can never
     * start a scroll again — the chat looks frozen while every other screen keeps working.
     *
     * @param cancelGesture also feed the list a cancel so a half-finished drag is closed
     */
    private static void releaseTouches(View cell, boolean cancelGesture) {
        View list = recyclerOf(cell);
        if (list == null) return;
        try {
            if (list instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) list).requestDisallowInterceptTouchEvent(false);
            }
        } catch (Throwable ignored) {
        }
        if (!cancelGesture) return;
        try {
            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent cancel = android.view.MotionEvent.obtain(
                    now, now, android.view.MotionEvent.ACTION_CANCEL, 0f, 0f, 0);
            list.dispatchTouchEvent(cancel);
            cancel.recycle();
            Logger.w("Inline: released the list's touch hand-off");
        } catch (Throwable ignored) {
        }
    }

    /**
     * Clears the message object the cell is currently bound to, returning the field it was in.
     *
     * <p>Matched by identity, not by name: R8 renames every field of {@code ChatMessageCell}, but
     * the one that holds the very object we are looking at can only be the bind handle.
     */
    private static Field detachBound(View cell, Object messageObject) {
        // The client's own handle first: the mapping usually names it, and clearing the wrong
        // MessageObject-typed field (a cell keeps more than one) corrupts the pressed state.
        String mapped = Obfuscate.getFieldName("ChatMessageCell", "currentMessageObject");
        for (String name : new String[]{mapped, "currentMessageObject"}) {
            if (name == null || name.isEmpty()) continue;
            Field f = ReflectHelper.findFieldIfExists(cell.getClass(), name);
            if (f == null) continue;
            try {
                f.setAccessible(true);
                if (f.get(cell) == messageObject) {
                    f.set(cell, null);
                    return f;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Class<?> c = cell.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!f.getType().getName().equals(messageObject.getClass().getName())) continue;
                try {
                    f.setAccessible(true);
                    if (f.get(cell) != messageObject) continue;
                    f.set(cell, null);
                    return f;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /**
     * Asks the chat list to re-bind the row holding {@code cell}, the same call the client makes
     * after a translation arrives ({@code chatAdapter.updateRowAtPosition}).
     *
     * <p>{@code notifyItemChanged} is refused while the list is laying out, and the probe for that
     * state ({@code RecyclerView.isComputingLayout}) is not reliable in a shrunk build — it is
     * stripped by R8 because nothing in the client calls it, which made every refresh fail. The
     * call is therefore attempted directly and simply retried on the next frame.
     */
    private static void refreshRow(View cell) {
        final View list = recyclerOf(cell);
        if (list == null) {
            Logger.w("Inline: no chat list above the cell, row not refreshed");
            return;
        }
        MAIN.post(() -> attemptRefresh(list, cell, 0));
    }

    /**
     * {@code notifyItemChanged} is rejected while the list is scrolling or laying out, which is
     * exactly what happens right after a translation (the finger is still on the screen). A few
     * attempts spaced out over ~200 ms get past that without ever touching the list mid-pass.
     */
    private static void attemptRefresh(View list, View cell, int attempt) {
        String reason = refreshRowOnce(list, cell, attempt);
        if (reason == null) return;
        if (attempt >= 3) {
            // No adapter position means the cell is not reachable as a row (the client keeps a
            // second view hierarchy for groups and animating rows). A layout request still makes
            // the list measure it again, which is all the row height needs.
            try {
                cell.requestLayout();
                list.requestLayout();
                Logger.w("Inline: row not refreshed (" + reason + "), asked for a layout instead");
            } catch (Throwable t) {
                Logger.w("Inline: row not refreshed (" + reason + ")");
            }
            return;
        }
        MAIN.postDelayed(() -> attemptRefresh(list, cell, attempt + 1), 70L);
    }

    /** @return null on success, otherwise why it could not be done */
    private static String refreshRowOnce(View list, View cell, int attempt) {
        try {
            int position = positionOf(list, cell);
            if (position < 0) return "no adapter position";
            Object adapter = call(list, "getAdapter", new Class<?>[0]);
            if (adapter == null) return "no adapter";
            Method notify = findMethod(adapter.getClass(), "notifyItemChanged", int.class);
            if (notify == null) return "adapter has no notifyItemChanged";
            notify.setAccessible(true);
            notify.invoke(adapter, position);
            Logger.w("Inline: row refreshed at " + position
                    + (attempt > 0 ? " (attempt " + (attempt + 1) + ")" : ""));
            return null;
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            return cause.getClass().getSimpleName() + ": " + cause.getMessage();
        }
    }

    private static View recyclerOf(View cell) {
        for (View v = cell; v != null && v.getParent() instanceof View; ) {
            View parent = (View) v.getParent();
            if (isRecycler(parent)) return parent;
            v = parent;
        }
        return null;
    }

    /**
     * Gives the chat its vertical scrolling back.
     *
     * <p>A long press opens the message menu as a popup window, and the client locks the list for
     * the duration of that menu: {@code chatLayoutManager.setCanScrollVertically(false)}. The lock
     * lives inside the layout manager and {@code RecyclerView} asks it on every touch - while it
     * answers false a drag is not turned into a scroll at all, so the chat looks alive but never
     * moves. Only the menu's own {@code dismiss()} clears it, and that runs behind
     * {@code if (scrimPopupWindow != this) return;}, so a menu that was replaced or already
     * dropped leaves the list locked.
     *
     * <p>Both the setter and {@code canScrollVertically()} are gone from this build (R8 inlined the
     * one-line getter into {@code RecyclerView} and deleted it), so the flag is located by shape:
     * the chat layout manager is the one class in the chain that declares a single boolean field
     * next to a single {@code (Z)V} setter - which is exactly {@code GridLayoutManagerFixed} with
     * its {@code canScrollVertically} flag.
     */
    private static void restoreVerticalScroll(View cell) {
        if (cell == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> restoreVerticalScroll(cell));
            return;
        }
        if (!cell.isAttachedToWindow() || !cell.hasWindowFocus()) {
            // A menu is still on top (or the row is gone); it will unlock the list itself.
            return;
        }
        View list = recyclerOf(cell);
        if (list == null) return;
        Object lm;
        try {
            Method get = findMethod(list.getClass(), "getLayoutManager", new Class<?>[0]);
            lm = get != null ? get.invoke(list) : null;
        } catch (Throwable t) {
            return;
        }
        if (lm == null) {
            Logger.w("Inline: the list reports no layout manager, scroll lock not checked");
            return;
        }
        // When the getter survived, use it: it is the only trustworthy reader of the flag.
        Method can = findMethod(lm.getClass(), "canScrollVertically", new Class<?>[0]);
        if (can != null) {
            try {
                Object value = can.invoke(lm);
                if (value instanceof Boolean && (Boolean) value) return;
            } catch (Throwable ignored) {
            }
        }
        Field flag = null;
        Class<?> owner = null;
        // First pass: the exact shape of GridLayoutManagerFixed - one boolean next to one (Z)V
        // setter. Second pass drops the setter requirement, because R8 may inline the one-line
        // setter into ChatActivity and delete it, leaving only the field.
        for (int pass = 0; pass < 2 && flag == null; pass++) {
            for (Class<?> c = lm.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                int bools = 0;
                int setters = 0;
                Field candidate = null;
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType() != boolean.class) continue;
                    bools++;
                    candidate = f;
                }
                for (Method m : c.getDeclaredMethods()) {
                    if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
                    if (m.getParameterCount() == 1 && m.getParameterTypes()[0] == boolean.class) setters++;
                }
                if (bools == 1 && (pass == 1 || setters >= 1)) {
                    flag = candidate;
                    owner = c;
                    break;
                }
            }
        }
        if (flag == null) {
            Logger.w("Inline: scroll lock flag not found on " + lm.getClass().getName());
            return;
        }
        try {
            flag.setAccessible(true);
            if (flag.getBoolean(lm)) {
                Logger.w("Inline: the chat list was not scroll-locked");
                return;
            }
            flag.setBoolean(lm, true);
            Logger.w("Inline: chat scrolling restored (" + owner.getSimpleName() + "." + flag.getName() + ")");
        } catch (Throwable t) {
            Logger.w("Inline: could not unlock the chat list: " + t);
        }
    }

    /** Adapter position of the row, via the list when the method survived, else via its holder. */
    private static int positionOf(View list, View cell) {
        try {
            Method m = findMethod(list.getClass(), "getChildAdapterPosition", View.class);
            if (m != null) {
                Object pos = m.invoke(list, cell);
                if (pos instanceof Integer && (Integer) pos >= 0) return (Integer) pos;
            }
        } catch (Throwable ignored) {
        }
        try {
            Method holderOf = findMethod(list.getClass(), "getChildViewHolder", View.class);
            if (holderOf != null) {
                Object holder = holderOf.invoke(list, cell);
                if (holder != null) {
                    Method pos = findMethod(holder.getClass(), "getAdapterPosition", new Class<?>[0]);
                    if (pos == null) {
                        pos = findMethod(holder.getClass(), "getAbsoluteAdapterPosition", new Class<?>[0]);
                    }
                    if (pos != null) {
                        Object value = pos.invoke(holder);
                        if (value instanceof Integer && (Integer) value >= 0) return (Integer) value;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // The list does not know this view as its child (rows that are animating, or a cell the
        // adapter has already rebuilt). The view itself does: RecyclerView stores the row in the
        // LayoutParams it attached to it.
        try {
            Object lp = cell.getLayoutParams();
            if (lp != null) {
                for (String name : new String[]{"getViewLayoutPosition", "getAbsoluteAdapterPosition"}) {
                    Method m = findMethod(lp.getClass(), name, new Class<?>[0]);
                    if (m == null) continue;
                    Object value = m.invoke(lp);
                    if (value instanceof Integer && (Integer) value >= 0) return (Integer) value;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static Object call(Object target, String name, Class<?>[] types) throws Exception {
        Method m = findMethod(target.getClass(), name, types);
        if (m == null) return null;
        m.setAccessible(true);
        return m.invoke(target);
    }

    /** Looks the method up on the class and its parents, so a renamed shim class still matches. */
    private static Method findMethod(Class<?> cls, String name, Class<?>... types) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, types);
                m.setAccessible(true);
                return m;
            } catch (Throwable ignored) {
            }
        }
        try {
            Method m = cls.getMethod(name, types);
            m.setAccessible(true);
            return m;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isRecycler(View view) {
        for (Class<?> c = view.getClass(); c != null; c = c.getSuperclass()) {
            if ("androidx.recyclerview.widget.RecyclerView".equals(c.getName())) return true;
        }
        // R8 may rename the androidx class; the list is still recognisable by what it can do.
        return findMethod(view.getClass(), "getChildAdapterPosition", View.class) != null
                && findMethod(view.getClass(), "getLayoutManager", new Class<?>[0]) != null;
    }

    // ---------------------------------------------------------------------
    // Painting
    // ---------------------------------------------------------------------

    /**
     * Writes {@code displayText} into the bubble and re-measures it.
     *
     * @return false when the client refused the text, in which case the caller keeps its panel.
     */
    static boolean apply(Object messageObject, String displayText, String lang) {
        if (messageObject == null || displayText == null) return false;
        probe();
        if (!ready) return false;

        if (Looper.myLooper() == Looper.getMainLooper()) {
            View cell = cellFor(messageObject);
            if (!applyOnMain(messageObject, displayText, lang, cell)) return false;
            if (cell != null) relayout(cell, messageObject);
            return true;
        }
        final boolean[] ok = new boolean[1];
        final CountDownLatch latch = new CountDownLatch(1);
        MAIN.post(() -> {
            try {
                View cell = cellFor(messageObject);
                if (applyOnMain(messageObject, displayText, lang, cell)) {
                    if (cell != null) relayout(cell, messageObject);
                    ok[0] = true;
                }
            } catch (Throwable t) {
                Logger.w("Inline: paint failed: " + t);
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return ok[0];
    }

    private static boolean applyOnMain(Object messageObject, String displayText, String lang,
                                       View cell) {
        Field owner = ownerField;
        if (owner == null) return false;
        if (cell == null) {
            // The cached cell may have been collected while the batch was in flight; the caption
            // can only be located through the view that drew it.
            cell = cellFor(messageObject);
        }
        try {
            Object message = owner.get(messageObject);
            if (message == null) return false;

            String langTag = lang != null && !lang.isEmpty()
                    ? lang : TranslatorConfig.getState().targetLangOverride;

            // Source entities describe the original string; keeping them would push spans past the
            // end of the translation and leave the bubble blank.
            clearEntities(message);

            boolean nativePath = installTranslatedText(message, displayText, langTag);

            if (!holdsText(messageObject, displayText)) {
                Method sink = applyTextMethod;
                if (sink == null) {
                    Logger.w("Inline: no text sink, this client cannot repaint bubbles");
                    return false;
                }
                try {
                    sink.invoke(messageObject, displayText);
                } catch (Throwable t) {
                    Logger.w("Inline: the client rejected the text: " + t);
                    return false;
                }
            }
            if (!holdsText(messageObject, displayText)) {
                Logger.w("Inline: the bubble kept the source text, this is not a text bubble");
                return false;
            }
            // Media bubbles draw their text from a second layout; the text sink above cannot reach
            // it, so the caption is rewritten here or the photo keeps its original caption.
            boolean caption = paintCaption(messageObject, cell, displayText);
            int tw = -1;
            try {
                tw = textWidthField != null ? (int) textWidthField.get(messageObject) : -1;
            } catch (Throwable ignored) {
            }
            Logger.w("Inline: painted (lang=" + langTag + " native=" + nativePath
                    + " caption=" + caption
                    + " len=" + displayText.length() + " tw=" + tw + ")");
            return true;
        } catch (Throwable t) {
            Logger.w("Inline: paint failed: " + t);
            return false;
        }
    }

    /** Builds {@code messageOwner.translatedText} and its language tag, like the client does. */
    private static boolean installTranslatedText(Object message, String text, String lang) {
        if (translatedTextField == null || textWithEntitiesCtor == null) return false;
        try {
            Object holder = textWithEntitiesCtor.newInstance();
            if (tweTextField != null) tweTextField.set(holder, text);
            if (tweEntitiesField != null) tweEntitiesField.set(holder, new ArrayList<>());
            translatedTextField.set(message, holder);
            if (translatedLangField != null && lang != null && !lang.isEmpty()) {
                translatedLangField.set(message, lang);
            }
            return translatedTextField.get(message) == holder;
        } catch (Throwable t) {
            Logger.w("Inline: could not attach translatedText: " + t);
            return false;
        }
    }

    /**
     * Drops the entity list of the message. The translation is plain text, so none of the original
     * formatting can apply to it; the client rebuilds the list on the next server update.
     *
     * <p>Only {@code entities} is touched — clearing every list on the message would also wipe
     * unrelated data such as restriction reasons.
     */
    private static void clearEntities(Object message) {
        Field target = entitiesFieldOf(message);
        if (target == null) return;
        try {
            target.setAccessible(true);
            Object value = target.get(message);
            if (value instanceof List) {
                if (!((List<?>) value).isEmpty()) {
                    ENTITIES.put(String.valueOf(System.identityHashCode(message)),
                            new ArrayList<>((List<?>) value));
                }
                ((List<?>) value).clear();
            } else if (value == null) {
                target.set(message, new ArrayList<>());
            }
        } catch (Throwable ignored) {
        }
    }

    /** The message's entity list field, named when R8 kept the name, else inferred by content. */
    private static Field entitiesFieldOf(Object message) {
        if (message == null) return null;
        Field target = null;
        for (Field f : message.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (!List.class.isAssignableFrom(f.getType())) continue;
            if ("entities".equals(f.getName())) {
                target = f;
                break;
            }
        }
        if (target == null) {
            for (Field f : message.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!List.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(message);
                    if (!(v instanceof List) || ((List<?>) v).isEmpty()) continue;
                    Object first = ((List<?>) v).get(0);
                    if (first == null) continue;
                    if (!first.getClass().getName().contains("Entity")) continue;
                    target = f;
                    break;
                } catch (Throwable ignored) {
                }
            }
        }
        if (target != null) target.setAccessible(true);
        return target;
    }

    /** True when one of the message's text fields now holds exactly {@code text}. */
    private static boolean holdsText(Object messageObject, String text) {
        return fieldHolding(messageObject, text) != null;
    }

    /** The first message field holding exactly {@code text}, or null. */
    private static Field fieldHolding(Object messageObject, String text) {
        if (messageObject == null || text == null) return null;
        for (Field f : textFields) {
            try {
                Object v = f.get(messageObject);
                if (v instanceof CharSequence && text.contentEquals((CharSequence) v)) return f;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String key(long dialogId, int msgId) {
        return dialogId + ":" + msgId;
    }

    /** Keeps the override so a reloaded message is repainted without asking again. */
    static void remember(long dialogId, int msgId, String displayText, String sourceText) {
        if (dialogId == 0L || msgId == 0 || displayText == null) return;
        String key = key(dialogId, msgId);
        OVERRIDES.put(key, displayText);
        if (sourceText != null) SOURCES.put(key, sourceText);
    }

    /**
     * Undoes every in-bubble translation and restores the source text.
     *
     * <p>Called when the chat is closed: the translation is a rendering of the message, not an edit
     * of it, so re-opening the chat has to show the original again. The client's own text sink puts
     * the source string back and the entity list dropped before painting is reinstated.
     */
    static void revertAll(String reason) {
        if (OVERRIDES.isEmpty()) return;
        final List<String> keys;
        synchronized (OVERRIDES) {
            keys = new ArrayList<>(OVERRIDES.keySet());
        }
        Logger.w("Inline: restoring " + keys.size() + " bubbles (" + reason + ")");
        MAIN.post(() -> {
            int restored = 0;
            for (String k : keys) {
                String source = SOURCES.get(k);
                WeakReference<Object> ref = MESSAGES.get(k);
                Object messageObject = ref != null ? ref.get() : null;
                OVERRIDES.remove(k);
                SOURCES.remove(k);
                if (messageObject == null || source == null) continue;
                try {
                    if (restoreSource(messageObject, source)) restored++;
                } catch (Throwable t) {
                    Logger.w("Inline: could not restore " + k + ": " + t);
                }
            }
            Logger.w("Inline: restored " + restored + "/" + keys.size() + " bubbles");
        });
    }

    private static boolean restoreSource(Object messageObject, String source) {
        Field owner = ownerField;
        if (owner == null) return false;
        try {
            Object message = owner.get(messageObject);
            if (message == null) return false;
            if (translatedTextField != null) translatedTextField.set(message, null);
            if (translatedLangField != null) translatedLangField.set(message, "");
            Object entities = ENTITIES.remove(String.valueOf(System.identityHashCode(message)));
            if (entities != null) {
                Field ef = entitiesFieldOf(message);
                if (ef != null) ef.set(message, entities);
            }
            if (applyTextMethod != null) {
                applyTextMethod.invoke(messageObject, source);
            }
            Field caption = captionField;
            if (caption != null) {
                try {
                    Object current = caption.get(messageObject);
                    if (current instanceof CharSequence && ((CharSequence) current).length() > 0) {
                        caption.set(messageObject, current instanceof android.text.Spanned
                                ? new android.text.SpannableStringBuilder(source) : source);
                    }
                } catch (Throwable ignored) {
                }
            }
            return holdsText(messageObject, source);
        } catch (Throwable t) {
            return false;
        }
    }
}
