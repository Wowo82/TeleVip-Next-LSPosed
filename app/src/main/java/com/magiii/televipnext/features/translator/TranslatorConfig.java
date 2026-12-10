package com.magiii.televipnext.features.translator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.logging.Logger;

import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Persistent configuration and provider definitions for TeleVip Next's
 * Third-Party Translator Provider engine.
 */
public final class TranslatorConfig {

    /** 3: in-bubble output became opt-in; the client's own sheet is the default again. */
    public static final int SCHEMA_VERSION = 3;

    public static final String PROVIDER_GOOGLE = "google";
    public static final String PROVIDER_BING = "bing";
    public static final String PROVIDER_YANDEX = "yandex";
    public static final String PROVIDER_DEEPL = "deepl";
    public static final String PROVIDER_OPENAI = "openai";

    public static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1";
    public static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";

    /** Translated text replaces the original bubble text (Telegram's native behaviour). */
    public static final int DISPLAY_REPLACE = 0;
    /** Translated text is shown first, followed by a blank line and the original text. */
    public static final int DISPLAY_BILINGUAL = 1;

    public static final String[] ALL_PROVIDERS = new String[]{
            PROVIDER_GOOGLE,
            PROVIDER_BING,
            PROVIDER_YANDEX,
            PROVIDER_DEEPL,
            PROVIDER_OPENAI
    };

    /** Supported explicit target language override options (empty = Auto / Telegram). */
    public static final String[][] TARGET_LANG_OPTIONS = new String[][]{
            {"", "Auto"},
            {"en", "English"},
            {"vi", "Tiếng Việt"},
            {"zh-CN", "简体中文"},
            {"zh-TW", "繁體中文"},
            {"ru", "Русский"},
            {"uk", "Українська"},
            {"ja", "日本語"},
            {"ko", "한국어"},
            {"es", "Español"},
            {"fr", "Français"},
            {"de", "Deutsch"},
            {"pt", "Português"},
            {"it", "Italiano"},
            {"ar", "العربية"},
            {"fa", "فارسی"},
            {"id", "Bahasa Indonesia"},
            {"tr", "Türkçe"},
            {"hi", "हिन्दी"},
            {"th", "ไทย"}
    };

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final AtomicInteger VERSION = new AtomicInteger(1);
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile State cachedState;

    private TranslatorConfig() {}

    public static final class State {
        public int schemaVersion = SCHEMA_VERSION;
        public boolean enabled = false;
        public String provider = PROVIDER_GOOGLE;
        public boolean unlockChatTranslate = true;
        public boolean autoFallback = true;
        public int displayMode = DISPLAY_REPLACE;
        /**
         * Write the translation into the message bubble instead of opening the translate panel.
         *
         * <p>Off by default: rewriting {@code messageText} behind the client's back also has to win
         * against its cached text layout, and every miss shows up as a clipped or mis-sized bubble.
         * The client's own sheet draws the same translation with its own metrics, so it is the
         * default output and this switch is only for the users who prefer the inline look.
         */
        public boolean inlineInBubble = false;
        /**
         * Schema generation in which the user last ticked the in-bubble switch.
         *
         * <p>Separate from {@link #inlineInBubble} on purpose: a state file can be written by paths
         * that never touched that switch (a restore, a settings sheet built from an older copy), and
         * those would silently switch the output back to the bubble. Only a real tap on the switch
         * raises this, so an old {@code true} without it stays inert.
         */
        public int inlineOptIn = 0;
        public String targetLangOverride = "";
        public String deeplApiKey = "";
        public String deeplCustomUrl = "";
        public String openaiBaseUrl = DEFAULT_OPENAI_BASE_URL;
        public String openaiApiKey = "";
        public String openaiModel = DEFAULT_OPENAI_MODEL;
        public String openaiPrompt = "";

        public State copy() {
            State s = new State();
            s.schemaVersion = SCHEMA_VERSION;
            s.enabled = enabled;
            s.provider = provider;
            s.unlockChatTranslate = unlockChatTranslate;
            s.autoFallback = autoFallback;
            s.displayMode = displayMode;
            s.inlineInBubble = inlineInBubble;
            s.inlineOptIn = inlineOptIn;
            s.targetLangOverride = targetLangOverride;
            s.deeplApiKey = deeplApiKey;
            s.deeplCustomUrl = deeplCustomUrl;
            s.openaiBaseUrl = openaiBaseUrl;
            s.openaiApiKey = openaiApiKey;
            s.openaiModel = openaiModel;
            s.openaiPrompt = openaiPrompt;
            return s;
        }

        public void normalize() {
            // Anything older than schema 3 may carry inlineInBubble=true from an earlier build
            // (it was the default there, and 1.6.5 also wrote it back on every settings save).
            // The panel is what those installs expect, so the flag is dropped once.
            boolean legacyInline = schemaVersion < 3;
            schemaVersion = SCHEMA_VERSION;
            if (legacyInline) {
                inlineInBubble = false;
                inlineOptIn = 0;
            }
            if (inlineOptIn < 0 || inlineOptIn > SCHEMA_VERSION) {
                inlineOptIn = 0;
            }
            provider = normalizeProvider(provider);
            displayMode = normalizeDisplayMode(displayMode);
            targetLangOverride = safeTrim(targetLangOverride);
            deeplApiKey = safeTrim(deeplApiKey);
            deeplCustomUrl = safeTrim(deeplCustomUrl);
            openaiBaseUrl = safeTrim(openaiBaseUrl);
            if (openaiBaseUrl.isEmpty()) {
                openaiBaseUrl = DEFAULT_OPENAI_BASE_URL;
            }
            openaiApiKey = safeTrim(openaiApiKey);
            openaiModel = safeTrim(openaiModel);
            if (openaiModel.isEmpty()) {
                openaiModel = DEFAULT_OPENAI_MODEL;
            }
            openaiPrompt = safeTrim(openaiPrompt);
        }
    }

    public static int getVersion() {
        return VERSION.get();
    }

    public static void addListener(Runnable listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void removeListener(Runnable listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

    public static boolean isEnabled() {
        return getState().enabled;
    }

    /** True only when the user actually ticked the in-bubble switch (see {@code inlineOptIn}). */
    public static boolean isInlineEnabled() {
        State s = getState();
        return s.inlineInBubble && s.inlineOptIn > 0;
    }

    /** Records a real tap on the in-bubble switch, which is the only thing that enables it. */
    public static void setInlineInBubble(boolean on) {
        State s = getMutableCopy();
        s.inlineInBubble = on;
        s.inlineOptIn = on ? SCHEMA_VERSION : 0;
        saveState(s);
    }

    public static State getState() {
        State s = cachedState;
        if (s != null) return s;
        synchronized (TranslatorConfig.class) {
            if (cachedState == null) {
                cachedState = loadFromPrefs();
            }
            return cachedState;
        }
    }

    public static State getMutableCopy() {
        return getState().copy();
    }

    public static void saveState(State newState) {
        if (newState == null) return;
        State clean = newState.copy();
        clean.normalize();
        Logger.w("Translator: config saved (inline=" + clean.inlineInBubble
                + " optIn=" + clean.inlineOptIn + " enabled=" + clean.enabled
                + " provider=" + clean.provider + ")");
        synchronized (TranslatorConfig.class) {
            cachedState = clean;
            VERSION.incrementAndGet();
            try {
                ConfigPreferences.putBoolean(Keys.TranslatorProvider, clean.enabled);
                ConfigPreferences.putString(Keys.TranslatorProviderData, GSON.toJson(clean));
            } catch (Throwable t) {
                Logger.e(t);
            }
        }
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Throwable t) {
                Logger.e(t);
            }
        }
    }

    public static void reloadFromPrefs() {
        synchronized (TranslatorConfig.class) {
            cachedState = loadFromPrefs();
            VERSION.incrementAndGet();
        }
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Throwable t) {
                Logger.e(t);
            }
        }
    }

    public static int normalizeDisplayMode(int raw) {
        return raw == DISPLAY_BILINGUAL ? DISPLAY_BILINGUAL : DISPLAY_REPLACE;
    }

    public static String normalizeProvider(String raw) {
        if (raw == null) return PROVIDER_GOOGLE;
        String clean = raw.trim().toLowerCase(Locale.US);
        for (String p : ALL_PROVIDERS) {
            if (p.equals(clean)) return p;
        }
        return PROVIDER_GOOGLE;
    }

    public static String getProviderDisplayName(String provider) {
        switch (normalizeProvider(provider)) {
            case PROVIDER_BING:
                return "Microsoft Bing";
            case PROVIDER_YANDEX:
                return "Yandex Translate";
            case PROVIDER_DEEPL:
                return "DeepL / DeepLX";
            case PROVIDER_OPENAI:
                return "OpenAI AI";
            case PROVIDER_GOOGLE:
            default:
                return "Google Translate";
        }
    }

    public static String getProviderShortName(String provider) {
        switch (normalizeProvider(provider)) {
            case PROVIDER_BING:
                return "Bing";
            case PROVIDER_YANDEX:
                return "Yandex";
            case PROVIDER_DEEPL:
                return "DeepL";
            case PROVIDER_OPENAI:
                return "OpenAI";
            case PROVIDER_GOOGLE:
            default:
                return "Google";
        }
    }

    public static String getTargetLangLabel(String code, String autoLabel) {
        if (code == null || code.trim().isEmpty()) {
            return autoLabel;
        }
        String clean = code.trim();
        for (String[] opt : TARGET_LANG_OPTIONS) {
            if (opt[0].equalsIgnoreCase(clean)) {
                return opt[1];
            }
        }
        return clean.toUpperCase(Locale.US);
    }

    public static String formatSummaryLabel(State state, String offLabel) {
        if (state == null || !state.enabled) {
            return offLabel;
        }
        String name = getProviderShortName(state.provider);
        if (state.targetLangOverride != null && !state.targetLangOverride.trim().isEmpty()) {
            return name + " \u00B7 " + state.targetLangOverride.trim().toUpperCase(Locale.US);
        }
        return name;
    }

    private static State loadFromPrefs() {
        State state = null;
        try {
            String json = ConfigPreferences.getString(Keys.TranslatorProviderData);
            if (json != null && !json.trim().isEmpty()) {
                state = GSON.fromJson(json, State.class);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        if (state == null) {
            state = new State();
        }
        if (ConfigPreferences.contains(Keys.TranslatorProvider)) {
            state.enabled = ConfigPreferences.getBoolean(Keys.TranslatorProvider);
        }
        state.normalize();
        return state;
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    /** Test hook to reset in-memory cached state between unit tests. */
    static void resetForTests(State state) {
        cachedState = state;
        VERSION.incrementAndGet();
    }
}
