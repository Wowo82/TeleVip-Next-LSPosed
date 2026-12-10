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
 * <p>The rich-text entries of the source message are dropped first: their offsets describe the
 * original string and would land far outside the translation, which is what turned the previous
 * build into a tall, empty bubble.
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
    private static volatile Method refreshTranslationMethod;
    private static volatile Class<?> textWithEntitiesCls;
    private static volatile Constructor<?> textWithEntitiesCtor;
    private static volatile Field tweTextField;
    private static volatile Field tweEntitiesField;
    private static volatile Field translatedTextField;
    private static volatile Field translatedLangField;
    private static volatile Field textWidthField;
    private static volatile Field msgIdField;
    private static volatile Field peerField;
    private static volatile Field peerUserIdField;
    private static volatile Field peerChatIdField;
    private static volatile Field peerChannelIdField;
    private static volatile List<Field> textFields = Collections.emptyList();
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
                    refreshTranslationMethod = findRefreshTranslation(moCls, note);
                    textFields = findTextFields(moCls);
                    textWidthField = ReflectHelper.findFieldIfExists(moCls, "textWidth");
                    if (textWidthField != null) textWidthField.setAccessible(true);
                    if (msgCls != null) resolveMessageIds(msgCls);
                    if (msgCls != null) resolveTranslatedText(msgCls, note);
                    note.append("textFields=").append(textFields.size());
                }
            } catch (Throwable t) {
                note.append("probe failed: ").append(t);
            }
            probeNote = note.toString();
            ready = ownerField != null && (applyTextMethod != null || translatedTextField != null);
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
     * The client's translation refresh ({@code boolean updateTranslation(boolean)}): it flips the
     * "translated" flag and re-applies the translated text through the client's own path.
     */
    private static Method findRefreshTranslation(Class<?> moCls, StringBuilder note) {
        String mapped = Obfuscate.getMethodName("MessageObject", "updateTranslation");
        for (String name : new String[]{mapped, "updateTranslation"}) {
            Method m = ReflectHelper.findMethodInHierarchy(moCls, name, boolean.class);
            if (m != null && m.getReturnType() == boolean.class) {
                note.append("refresh=").append(m.getName()).append("/name; ");
                return m;
            }
        }
        // Renamed by R8: a boolean-returning boolean(boolean) is unambiguous on this class.
        List<Method> candidates = new ArrayList<>();
        for (Method m : moCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers())) continue;
            if (m.getReturnType() != boolean.class) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 1 && p[0] == boolean.class) candidates.add(m);
        }
        if (candidates.size() == 1) {
            candidates.get(0).setAccessible(true);
            note.append("refresh=").append(candidates.get(0).getName()).append("/sig; ");
            return candidates.get(0);
        }
        note.append("refresh missing(").append(candidates.size()).append(" cands");
        for (int i = 0; i < Math.min(4, candidates.size()); i++) {
            note.append(' ').append(candidates.get(i).getName());
        }
        note.append("); ");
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
        if (!holdsText(messageObject, display)) {
            // The client reloaded this message from the database: paint it again.
            if (!apply(messageObject, display, null)) return;
        }
        if (cell == null) return;
        final String text = display;
        final String source = SOURCES.get(key);
        // Never ask for a re-bind here: this runs from inside setMessageObject, so notifying the
        // adapter would bounce the same row forever. Writing the view it just filled is enough.
        MAIN.post(() -> paintCell(cell, text, source));
    }

    /**
     * Paints a small batch of bubbles in a single main-thread pass.
     *
     * <p>Used when the client itself asked for a translation ({@code messages.translateText}): the
     * response we hand back is accepted but not always applied to the visible cell, and the sheet
     * that follows is cancelled by the interception, so nothing would repaint otherwise.
     */
    static void applyBatch(final long dialogId, final int[] ids, final List<String> displays,
                           final String lang) {
        if (dialogId == 0L || ids == null || displays == null || ids.length == 0) return;
        final int total = Math.min(ids.length, displays.size());
        MAIN.post(() -> {
            int painted = 0;
            for (int i = 0; i < total; i++) {
                String d = displays.get(i);
                if (d == null || d.trim().isEmpty()) continue;
                Object messageObject = lookup(dialogId, ids[i]);
                if (messageObject == null) continue;
                if (holdsText(messageObject, d) || applyOnMain(messageObject, d, lang)) painted++;
            }
            Logger.w("Inline: batch paint on response (" + painted + "/" + total + " bubbles)");
        });
    }

    static Object lookup(long dialogId, int msgId) {
        if (dialogId == 0L || msgId == 0) return null;
        WeakReference<Object> ref = MESSAGES.get(key(dialogId, msgId));
        return ref != null ? ref.get() : null;
    }

    /** Re-lays out the bubble that shows this message. */
    static void refresh(long dialogId, int msgId) {
        View cell;
        synchronized (CELLS) {
            WeakReference<View> ref = CELLS.get(key(dialogId, msgId));
            cell = ref != null ? ref.get() : null;
        }
        if (cell == null) {
            Logger.w("Inline: no live cell for " + key(dialogId, msgId)
                    + ", the bubble repaints on its next bind");
            return;
        }
        String display = OVERRIDES.get(key(dialogId, msgId));
        if (display == null) return;
        final View target = cell;
        final String text = display;
        final String source = SOURCES.get(key(dialogId, msgId));
        MAIN.post(() -> repaint(target, text, source, 0));
    }

    /**
     * Makes the bubble show {@code display}.
     *
     * <p>Updating the model is not enough: {@code ChatMessageCell} builds its text layout inside
     * {@code setMessageObject} and keeps drawing that copy, so a plain layout pass leaves the source
     * string on screen. The only path that also re-measures the bubble is the adapter re-binding the
     * row — the model already carries the translation, so the client rebuilds everything itself.
     * Writing the bound text view stays as a fallback, and only when that view still shows the
     * source (R8 renames every field, so a blind "widest child" write could hit the time label).
     */
    private static void repaint(View cell, String display, String source, int attempt) {
        if (cell == null || display == null) return;
        // Replaying setMessageObject is the only call that also re-measures the bubble: the cell
        // cached its text layout and height inside that method, and a plain layout pass keeps them.
        // When it works the client fills the body view from the model itself, so writing that view
        // afterwards only re-breaks the lines against a width it has not measured yet - which is
        // what pushed the last character of a long Chinese line past the bubble edge.
        boolean rebound = MessageBubblePipeline.rebindCell(cell) || requestRebind(cell);
        boolean painted = !rebound && paintCell(cell, display, source);
        if (rebound || painted) {
            Logger.w("Inline: repaint ok (rebind=" + rebound + " view=" + painted
                    + " try=" + attempt + ")");
            if (rebound) {
                // The replayed bind builds the text before the cell has been measured at its new
                // width, so the layout can be wider than the body view and a long Chinese line runs
                // past the bubble edge. One pass after the layout settles rebuilds it at the width
                // the cell actually gave the view.
                cell.post(() -> settle(cell, display));
            }
            return;
        }
        if (attempt < 2) {
            // A bind or a scroll pass is in progress; the row can only be notified afterwards.
            MAIN.postDelayed(() -> repaint(cell, display, source, attempt + 1), 120);
            return;
        }
        Logger.w("Inline: repaint found nothing to update (len=" + display.length()
                + ", cell=" + cell.getClass().getName() + ")");
    }

    /**
     * Rebuilds the body text once the cell has settled at its final width.
     *
     * <p>A replayed {@code setMessageObject} re-creates the text while the view still carries the
     * width of the previous layout, so a translated line can end up wider than the bubble and get
     * clipped at its right edge. Setting the same string again after the layout pass makes
     * {@code TextView} rebuild it at the width the bubble actually gave the view.
     */
    private static void settle(View cell, String display) {
        try {
            android.widget.TextView tv = findBodyShowing(cell, display);
            if (tv == null) {
                Logger.w("Inline: reflow skipped (no body view holds the translation)");
                return;
            }
            int avail = tv.getWidth() - tv.getTotalPaddingLeft() - tv.getTotalPaddingRight();
            android.text.Layout layout = tv.getLayout();
            int layoutWidth = layout != null ? layout.getWidth() : -1;
            int over = layoutWidth - avail;
            Logger.w("Inline: reflow check (layout=" + layoutWidth + " avail=" + avail
                    + " cell=" + cell.getWidth() + " tvRight=" + tv.getRight() + ")");
            if (over <= 1) return;
            tv.setText(display);
            tv.forceLayout();
            tv.requestLayout();
            Logger.w("Inline: reflowed to " + avail + "px (was " + layoutWidth + "px)");
        } catch (Throwable t) {
            Logger.w("Inline: reflow failed: " + t);
        }
    }

    /** The body view of a bubble, matched by the text it currently shows. */
    private static android.widget.TextView findBodyShowing(View cell, String display) {
        List<android.widget.TextView> found = new ArrayList<>();
        collectTextViews(cell, found, 0);
        for (android.widget.TextView tv : found) {
            CharSequence t = tv.getText();
            if (t != null && display.contentEquals(t)) return tv;
        }
        return null;
    }

    /**
     * Asks the chat list to re-bind the row holding {@code cell}. Anchored on the androidx class so
     * Telegram's {@code RecyclerListView} subclass is matched too.
     */
    private static boolean requestRebind(View cell) {
        try {
            View list = null;
            for (View v = cell; v != null; ) {
                if (!(v.getParent() instanceof View)) break;
                View parent = (View) v.getParent();
                if (isRecycler(parent)) {
                    list = parent;
                    break;
                }
                v = parent;
            }
            if (list == null) return false;

            Class<?> base = Class.forName("androidx.recyclerview.widget.RecyclerView", false,
                    list.getClass().getClassLoader());
            Method computing = base.getMethod("isComputingLayout");
            if (Boolean.TRUE.equals(computing.invoke(list))) return false;

            int position = (Integer) base.getMethod("getChildAdapterPosition", View.class)
                    .invoke(list, cell);
            if (position < 0) return false;

            Method getAdapter = base.getMethod("getAdapter");
            Object adapter = getAdapter.invoke(list);
            if (adapter == null) return false;

            Method notify = getAdapter.getReturnType().getMethod("notifyItemChanged", int.class);
            notify.setAccessible(true);
            notify.invoke(adapter, position);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isRecycler(View view) {
        for (Class<?> c = view.getClass(); c != null; c = c.getSuperclass()) {
            if ("androidx.recyclerview.widget.RecyclerView".equals(c.getName())) return true;
        }
        return false;
    }

    /**
     * Replaces the drawn text of a bubble with the translation.
     *
     * <p>Only a text view that currently shows {@code source} is overwritten: the client draws
     * message bodies itself and a renamed client leaves no reliable handle on that view, so any
     * other match is a time label or a reply preview.
     */
    static boolean paintCell(View cell, String display, String source) {
        if (cell == null || display == null) return false;
        try {
            android.widget.TextView target = findMessageTextView(cell, display, source);
            if (target == null) return false;
            CharSequence current = target.getText();
            if (current != null && display.contentEquals(current)) return true;
            target.setText(display);
            return true;
        } catch (Throwable t) {
            Logger.w("Inline: could not write the bubble text: " + t);
            return false;
        }
    }

    /** The bubble's text view: the declared field when it survived, else the view showing source. */
    private static android.widget.TextView findMessageTextView(
            View cell, String display, String source) {
        for (Class<?> c = cell.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!android.widget.TextView.class.isAssignableFrom(f.getType())) continue;
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (!n.contains("messagetext")) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(cell);
                    if (v instanceof android.widget.TextView) return (android.widget.TextView) v;
                } catch (Throwable ignored) {
                }
            }
        }
        List<android.widget.TextView> found = new ArrayList<>();
        collectTextViews(cell, found, 0);
        if (source != null) {
            for (android.widget.TextView tv : found) {
                if (showsSource(tv, source, display)) return tv;
            }
            return null;
        }
        // No source known (a legacy entry): only accept a view that does not already hold the text.
        for (android.widget.TextView tv : found) {
            CharSequence t = tv.getText();
            if (t == null || t.length() < 2) continue;
            if (!display.contentEquals(t)) return tv;
        }
        return null;
    }

    private static boolean showsSource(android.widget.TextView tv, String source, String display) {
        CharSequence text = tv.getText();
        if (text == null) return false;
        String shown = text.toString().trim();
        if (shown.isEmpty() || display.contentEquals(shown)) return false;
        String wanted = source.trim();
        if (shown.equals(wanted)) return true;
        // Long messages are ellipsised by the client; compare the stable head instead.
        int head = Math.min(24, wanted.length());
        return head >= 4 && shown.startsWith(wanted.substring(0, head));
    }

    private static void collectTextViews(View view, List<android.widget.TextView> out, int depth) {
        if (depth > 6) return;
        if (view instanceof android.widget.TextView) {
            out.add((android.widget.TextView) view);
        }
        if (!(view instanceof android.view.ViewGroup)) return;
        android.view.ViewGroup group = (android.view.ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            collectTextViews(group.getChildAt(i), out, depth + 1);
        }
    }

    // ---------------------------------------------------------------------
    // Painting
    // ---------------------------------------------------------------------

    /**
     * Writes {@code displayText} into the bubble.
     *
     * @return false when the client refused the text, in which case the caller keeps its panel.
     */
    static boolean apply(Object messageObject, String displayText, String lang) {
        if (messageObject == null || displayText == null) return false;
        probe();
        if (!ready) return false;

        if (Looper.myLooper() == Looper.getMainLooper()) {
            return applyOnMain(messageObject, displayText, lang);
        }
        final boolean[] ok = new boolean[1];
        final CountDownLatch latch = new CountDownLatch(1);
        MAIN.post(() -> {
            try {
                ok[0] = applyOnMain(messageObject, displayText, lang);
            } catch (Throwable t) {
                Logger.w("Inline: paint failed: " + t);
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return ok[0];
    }

    private static boolean applyOnMain(Object messageObject, String displayText, String lang) {
        Field owner = ownerField;
        if (owner == null) return false;
        try {
            Object message = owner.get(messageObject);
            if (message == null) return false;

            String langTag = lang != null && !lang.isEmpty()
                    ? lang : TranslatorConfig.getState().targetLangOverride;

            // Source entities describe the original string; keeping them would push spans past the
            // end of the translation and leave the bubble blank.
            clearEntities(message);

            boolean nativePath = installTranslatedText(message, displayText, langTag);

            if (nativePath && refreshTranslationMethod != null) {
                try {
                    refreshTranslationMethod.invoke(messageObject, true);
                } catch (Throwable t) {
                    Logger.w("Inline: translation refresh refused: " + t);
                }
            }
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
            int tw = -1;
            try {
                tw = textWidthField != null ? (int) textWidthField.get(messageObject) : -1;
            } catch (Throwable ignored) {
            }
            Logger.w("Inline: painted (lang=" + langTag + " native=" + nativePath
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
        for (Field f : textFields) {
            try {
                Object v = f.get(messageObject);
                if (v instanceof CharSequence && text.contentEquals((CharSequence) v)) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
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
            if (refreshTranslationMethod != null) {
                try {
                    refreshTranslationMethod.invoke(messageObject, false);
                } catch (Throwable ignored) {
                }
            }
            return holdsText(messageObject, source);
        } catch (Throwable t) {
            return false;
        }
    }
}
