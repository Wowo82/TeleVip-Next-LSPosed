package com.magiii.televipnext.features.translator;

import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Clones {@code TL_iv$RichMessage} / {@code TL_iv$TL_inputRichMessage} trees into fresh
 * {@code TL_iv$RichMessage} instances without mutating Telegram's originals, extracts
 * translatable {@code TL_iv$textPlain} leaves in document order, and writes translated
 * strings back while preserving surrounding whitespace and rich formatting blocks.
 */
final class RichMessageTranslator {

    private static final int FLAG_RTL = 1;
    private static final int FLAG_PART = 2;

    private static final Set<String> NON_TRANSLATABLE_NODE_NAMES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "pageBlockPreformatted",
                    "pageBlockMath",
                    "pageBlockAnchor",
                    "pageBlockEmbed",
                    "textMath",
                    "textFixed",
                    "textAutoUrl",
                    "textAutoEmail",
                    "textAutoPhone",
                    "textEmail",
                    "textPhone",
                    "textBankCard",
                    "textCashtag",
                    "textTonAddress",
                    "textHashtag",
                    "textMention",
                    "textMentionName",
                    "textBotCommand",
                    "textAnchor",
                    "textCustomEmoji",
                    "textDate",
                    "textImage",
                    "textEmpty"
            )));

    private RichMessageTranslator() {}

    static final class TextSlot {
        final Object clonedTextPlain;
        final Field textField;
        final String leadingWs;
        final String trailingWs;

        TextSlot(Object clonedTextPlain, Field textField, String leadingWs, String trailingWs) {
            this.clonedTextPlain = clonedTextPlain;
            this.textField = textField;
            this.leadingWs = leadingWs;
            this.trailingWs = trailingWs;
        }
    }

    static final class PreparedBatch {
        final List<Object> clonedRichMessages;
        final List<String> coreTexts;
        private final List<TextSlot> slots;

        PreparedBatch(List<Object> clonedRichMessages, List<String> coreTexts, List<TextSlot> slots) {
            this.clonedRichMessages = clonedRichMessages;
            this.coreTexts = coreTexts;
            this.slots = slots;
        }

        boolean hasTranslatableTexts() {
            return !coreTexts.isEmpty();
        }

        void applyTranslations(List<String> translatedTexts, int displayMode) {
            if (translatedTexts == null) return;
            int count = Math.min(slots.size(), translatedTexts.size());
            for (int i = 0; i < count; i++) {
                String translated = translatedTexts.get(i);
                if (translated == null) continue;
                TextSlot slot = slots.get(i);
                String source = i < coreTexts.size() ? coreTexts.get(i) : null;
                String display = BilingualFormatter.combine(displayMode, translated, source);
                try {
                    slot.textField.set(slot.clonedTextPlain, slot.leadingWs + display + slot.trailingWs);
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        }

        Object buildResponse(Class<?> translatedRichMessageCls) {
            if (translatedRichMessageCls == null) return null;
            try {
                Object respObj = newInstanceNoArg(translatedRichMessageCls);
                if (respObj == null) return null;
                Field resultField = ReflectHelper.findFieldIfExists(translatedRichMessageCls, "result");
                if (resultField == null) return null;
                resultField.setAccessible(true);
                resultField.set(respObj, new ArrayList<>(clonedRichMessages));
                return respObj;
            } catch (Throwable t) {
                Logger.e(t);
                return null;
            }
        }
    }

    /**
     * Deep-clones each source {@code TL_iv$RichMessage} or {@code TL_iv$TL_inputRichMessage}
     * into a brand-new instance of {@code richMessageCls} and collects translatable text slots.
     * Returns {@code null} if {@code richMessageCls} cannot be instantiated or any source is null.
     */
    static PreparedBatch prepare(List<?> sourceRichMessages, Class<?> richMessageCls) {
        if (sourceRichMessages == null || sourceRichMessages.isEmpty() || richMessageCls == null) {
            return null;
        }
        String clonablePrefix = extractClonablePrefix(richMessageCls);
        List<Object> clonedList = new ArrayList<>(sourceRichMessages.size());
        List<String> coreTexts = new ArrayList<>();
        List<TextSlot> slots = new ArrayList<>();

        for (Object source : sourceRichMessages) {
            if (source == null) return null;
            Object cloned = cloneTopLevelRichMessage(source, richMessageCls, clonablePrefix, coreTexts, slots);
            if (cloned == null) return null;
            clonedList.add(cloned);
        }
        return new PreparedBatch(clonedList, coreTexts, slots);
    }

    private static Object cloneTopLevelRichMessage(
            Object source,
            Class<?> richMessageCls,
            String clonablePrefix,
            List<String> coreTexts,
            List<TextSlot> slots) {
        if (ReflectHelper.findFieldIfExists(source.getClass(), "blocks") == null) {
            return null;
        }
        Object target = newInstanceNoArg(richMessageCls);
        if (target == null) return null;

        boolean rtl = readBooleanField(source, "rtl", false);
        boolean isAlreadyRich = richMessageCls.isInstance(source);
        boolean part = isAlreadyRich && readBooleanField(source, "part", false);
        int flags = isAlreadyRich
                ? readIntField(source, "flags", (rtl ? FLAG_RTL : 0) | (part ? FLAG_PART : 0))
                : ((rtl ? FLAG_RTL : 0) | (part ? FLAG_PART : 0));

        setFieldIfExists(target, "flags", flags);
        setFieldIfExists(target, "rtl", rtl);
        setFieldIfExists(target, "part", part);

        setFieldIfExists(target, "photos", shallowCopyList(readObjectField(source, "photos")));
        setFieldIfExists(target, "documents", shallowCopyList(readObjectField(source, "documents")));

        Object rawBlocks = readObjectField(source, "blocks");
        ArrayList<Object> clonedBlocks = new ArrayList<>();
        if (rawBlocks instanceof List) {
            IdentityHashMap<Object, Object> visited = new IdentityHashMap<>();
            for (Object block : (List<?>) rawBlocks) {
                clonedBlocks.add(cloneNode(block, visited, clonablePrefix, false, coreTexts, slots));
            }
        }
        setFieldIfExists(target, "blocks", clonedBlocks);
        return target;
    }

    private static Object cloneNode(
            Object node,
            IdentityHashMap<Object, Object> visited,
            String clonablePrefix,
            boolean skipTranslate,
            List<String> coreTexts,
            List<TextSlot> slots) {
        if (node == null) return null;
        if (visited.containsKey(node)) {
            return visited.get(node);
        }
        Class<?> cls = node.getClass();
        if (!isClonableIvClass(cls, clonablePrefix)) {
            return node;
        }
        Object copy = newInstanceNoArg(cls);
        if (copy == null) {
            // Non-TL synthetic subclass without no-arg constructor: keep original untouched & unmutated
            visited.put(node, node);
            return node;
        }
        visited.put(node, copy);

        String simpleName = extractSimpleInnerName(cls, clonablePrefix);
        boolean childSkip = skipTranslate || NON_TRANSLATABLE_NODE_NAMES.contains(simpleName);
        boolean isTextPlain = "textPlain".equals(simpleName);

        List<Class<?>> hierarchy = new ArrayList<>(4);
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            hierarchy.add(c);
        }
        Collections.reverse(hierarchy);

        for (Class<?> c : hierarchy) {
            for (Field f : c.getDeclaredFields()) {
                int mods = f.getModifiers();
                if (Modifier.isStatic(mods) || Modifier.isFinal(mods)) continue;
                try {
                    f.setAccessible(true);
                    String fname = f.getName();
                    if (f.getType() == int.class
                            && ("cachedWidth".equals(fname) || "cachedHeight".equals(fname))) {
                        f.setInt(copy, 0);
                        continue;
                    }
                    Object val = f.get(node);
                    if (val == null) {
                        f.set(copy, null);
                    } else if (isTextPlain && !childSkip
                            && f.getType() == String.class && "text".equals(fname)) {
                        String raw = (String) val;
                        f.set(copy, raw);
                        recordTranslatableSlot(copy, f, raw, coreTexts, slots);
                    } else if (val instanceof List) {
                        List<?> srcList = (List<?>) val;
                        ArrayList<Object> clonedList = new ArrayList<>(srcList.size());
                        for (Object el : srcList) {
                            clonedList.add(cloneNode(el, visited, clonablePrefix, childSkip, coreTexts, slots));
                        }
                        f.set(copy, clonedList);
                    } else if (isClonableIvClass(val.getClass(), clonablePrefix)) {
                        boolean fieldSkip = "parentRichText".equals(fname) ? skipTranslate : childSkip;
                        f.set(copy, cloneNode(val, visited, clonablePrefix, fieldSkip, coreTexts, slots));
                    } else {
                        f.set(copy, val);
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        }
        return copy;
    }

    private static void recordTranslatableSlot(
            Object clonedTextPlain,
            Field textField,
            String raw,
            List<String> coreTexts,
            List<TextSlot> slots) {
        if (raw == null || raw.isEmpty()) return;
        int len = raw.length();
        int start = 0;
        while (start < len && Character.isWhitespace(raw.charAt(start))) {
            start++;
        }
        if (start >= len) return;
        int end = len;
        while (end > start && Character.isWhitespace(raw.charAt(end - 1))) {
            end--;
        }
        String core = raw.substring(start, end);
        if (TranslatorEngine.shouldSkipTranslation(core)) {
            return;
        }
        String leadingWs = start > 0 ? raw.substring(0, start) : "";
        String trailingWs = end < len ? raw.substring(end) : "";
        coreTexts.add(core);
        slots.add(new TextSlot(clonedTextPlain, textField, leadingWs, trailingWs));
    }

    private static String extractClonablePrefix(Class<?> richMessageCls) {
        String name = richMessageCls.getName();
        int dollar = name.lastIndexOf('$');
        return dollar >= 0 ? name.substring(0, dollar + 1) : (name + "$");
    }

    private static boolean isClonableIvClass(Class<?> cls, String clonablePrefix) {
        return cls != null && cls.getName().startsWith(clonablePrefix);
    }

    private static String extractSimpleInnerName(Class<?> cls, String clonablePrefix) {
        String name = cls.getName();
        return name.startsWith(clonablePrefix) ? name.substring(clonablePrefix.length()) : cls.getSimpleName();
    }

    private static Object newInstanceNoArg(Class<?> cls) {
        try {
            Constructor<?> ctor = cls.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ArrayList<Object> shallowCopyList(Object raw) {
        if (raw instanceof List) {
            return new ArrayList<>((List<?>) raw);
        }
        return new ArrayList<>();
    }

    private static Object readObjectField(Object obj, String fieldName) {
        if (obj == null || fieldName == null) return null;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), fieldName);
            if (f == null) return null;
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean readBooleanField(Object obj, String fieldName, boolean def) {
        if (obj == null || fieldName == null) return def;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), fieldName);
            if (f == null) return def;
            f.setAccessible(true);
            if (f.getType() == boolean.class) return f.getBoolean(obj);
            Object v = f.get(obj);
            return v instanceof Boolean ? (Boolean) v : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static int readIntField(Object obj, String fieldName, int def) {
        if (obj == null || fieldName == null) return def;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), fieldName);
            if (f == null) return def;
            f.setAccessible(true);
            if (f.getType() == int.class) return f.getInt(obj);
            Object v = f.get(obj);
            return v instanceof Number ? ((Number) v).intValue() : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static void setFieldIfExists(Object obj, String fieldName, Object value) {
        if (obj == null || fieldName == null) return;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), fieldName);
            if (f == null) return;
            f.setAccessible(true);
            f.set(obj, value);
        } catch (Throwable ignored) {
        }
    }
}
