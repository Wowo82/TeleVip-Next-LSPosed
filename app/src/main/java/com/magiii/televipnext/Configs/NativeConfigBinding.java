package com.magiii.televipnext.Configs;

import java.util.Objects;

/**
 * Immutable descriptor specifying how TeleVip Next can read and update
 * a client's native setting counterpart (in-memory cache + disk), including
 * read-and-disable bindings ({@link #supportsEnable()} == {@code false}) for
 * multi-option (int/enum) native settings.
 */
public final class NativeConfigBinding {

    public enum Kind {
        STATIC_ACCESSOR(true),
        ACCOUNT_STATIC_ACCESSOR(true),
        NEKO_CONFIG_ITEM(true),
        CHERRYGRAM_DELEGATE(true),
        SHARED_PREFS_BOOL(true),
        INU_CONFIG_ITEM(true),
        STATIC_INT_DISABLE(false),
        SHARED_PREFS_INT_DISABLE(false),
        INU_INT_DISABLE(false),
        IME_ACCOUNT_ENUM_DISABLE(false);

        final boolean supportsEnable;

        Kind(boolean supportsEnable) {
            this.supportsEnable = supportsEnable;
        }
    }

    public final Kind kind;
    public final String className;
    public final String getterMethod;
    public final String setterMethod;
    public final String mappingKey;
    public final String cacheMappingKey;
    public final String prefsName;
    public final String prefKey;
    public final boolean defaultValue;
    public final int defaultIntValue;
    public final int offIntValue;
    public final String gateKey;
    public final boolean gateDefault;
    public final boolean inverted;

    private NativeConfigBinding(
            Kind kind,
            String className,
            String getterMethod,
            String setterMethod,
            String mappingKey,
            String cacheMappingKey,
            String prefsName,
            String prefKey,
            boolean defaultValue,
            int defaultIntValue,
            int offIntValue,
            String gateKey,
            boolean gateDefault,
            boolean inverted) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.className = className;
        this.getterMethod = getterMethod;
        this.setterMethod = setterMethod;
        this.mappingKey = mappingKey;
        this.cacheMappingKey = cacheMappingKey;
        this.prefsName = prefsName;
        this.prefKey = prefKey;
        this.defaultValue = defaultValue;
        this.defaultIntValue = defaultIntValue;
        this.offIntValue = offIntValue;
        this.gateKey = gateKey;
        this.gateDefault = gateDefault;
        this.inverted = inverted;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be empty");
        }
        return value;
    }

    public boolean supportsEnable() {
        return kind.supportsEnable;
    }

    public static NativeConfigBinding staticAccessor(
            String className, String getterMethod, String setterMethod) {
        return new NativeConfigBinding(
                Kind.STATIC_ACCESSOR,
                requireNonBlank(className, "className"),
                requireNonBlank(getterMethod, "getterMethod"),
                requireNonBlank(setterMethod, "setterMethod"),
                null, null, null, null, false, 0, 0, null, false, false);
    }

    public static NativeConfigBinding accountStaticAccessor(
            String className, String getterMethod, String setterMethod) {
        return new NativeConfigBinding(
                Kind.ACCOUNT_STATIC_ACCESSOR,
                requireNonBlank(className, "className"),
                requireNonBlank(getterMethod, "getterMethod"),
                requireNonBlank(setterMethod, "setterMethod"),
                null, null, null, null, false, 0, 0, null, false, false);
    }

    public static NativeConfigBinding nekoConfigItem(String configClassName, String prefKey) {
        return new NativeConfigBinding(
                Kind.NEKO_CONFIG_ITEM,
                requireNonBlank(configClassName, "configClassName"),
                null, null, null, null, null,
                requireNonBlank(prefKey, "prefKey"),
                false, 0, 0, null, false, false);
    }

    public static NativeConfigBinding cherrygramDelegate(String mappingKey) {
        return new NativeConfigBinding(
                Kind.CHERRYGRAM_DELEGATE, null, null, null,
                requireNonBlank(mappingKey, "mappingKey"),
                null, null, null, false, 0, 0, null, false, false);
    }

    public static NativeConfigBinding sharedPrefsBool(
            String prefsName, String prefKey, boolean defaultValue) {
        return new NativeConfigBinding(
                Kind.SHARED_PREFS_BOOL, null, null, null,
                null, null,
                requireNonBlank(prefsName, "prefsName"),
                requireNonBlank(prefKey, "prefKey"),
                defaultValue, 0, 0, null, false, false);
    }

    public static NativeConfigBinding inuConfigItem(String configClassName, String prefKey) {
        return new NativeConfigBinding(
                Kind.INU_CONFIG_ITEM,
                requireNonBlank(configClassName, "configClassName"),
                null, null, null, null, null,
                requireNonBlank(prefKey, "prefKey"),
                false, 0, 0, null, false, false);
    }

    public static NativeConfigBinding staticIntDisable(
            String className, String getterMethod, String setterMethod, int offIntValue) {
        return new NativeConfigBinding(
                Kind.STATIC_INT_DISABLE,
                requireNonBlank(className, "className"),
                requireNonBlank(getterMethod, "getterMethod"),
                requireNonBlank(setterMethod, "setterMethod"),
                null, null, null, null, false, 0, offIntValue, null, false, false);
    }

    public static NativeConfigBinding sharedPrefsIntDisable(
            String prefsName, String prefKey, int defaultIntValue, int offIntValue) {
        return new NativeConfigBinding(
                Kind.SHARED_PREFS_INT_DISABLE, null, null, null,
                null, null,
                requireNonBlank(prefsName, "prefsName"),
                requireNonBlank(prefKey, "prefKey"),
                false, defaultIntValue, offIntValue, null, false, false);
    }

    public static NativeConfigBinding inuIntDisable(
            String configClassName, String prefKey, int offIntValue) {
        return new NativeConfigBinding(
                Kind.INU_INT_DISABLE,
                requireNonBlank(configClassName, "configClassName"),
                null, null, null, null, null,
                requireNonBlank(prefKey, "prefKey"),
                false, 0, offIntValue, null, false, false);
    }

    /**
     * Read-and-disable binding for iMe per-account enum settings accessed via
     * {@code accountClassName.getInstance(account).<settingsGetter>()} and persisted via
     * {@code <managerGetter>()}. Stores {@code settingsGetter} in {@link #getterMethod},
     * {@code managerGetter} in {@link #setterMethod}, and {@code offEnumName} in {@link #prefKey}.
     */
    public static NativeConfigBinding imeAccountEnumDisable(
            String accountClassName, String settingsGetter, String managerGetter, String offEnumName) {
        return new NativeConfigBinding(
                Kind.IME_ACCOUNT_ENUM_DISABLE,
                requireNonBlank(accountClassName, "accountClassName"),
                requireNonBlank(settingsGetter, "settingsGetter"),
                requireNonBlank(managerGetter, "managerGetter"),
                null, null, null,
                requireNonBlank(offEnumName, "offEnumName"),
                false, 0, 0, null, false, false);
    }

    public NativeConfigBinding withGate(String gateKey, boolean gateDefault) {
        if (kind != Kind.SHARED_PREFS_BOOL && kind != Kind.INU_CONFIG_ITEM) {
            throw new IllegalStateException(
                    "withGate is only valid for SHARED_PREFS_BOOL and INU_CONFIG_ITEM bindings");
        }
        if (inverted) {
            throw new IllegalStateException("gateKey cannot be combined with inverted()");
        }
        return new NativeConfigBinding(
                kind, className, getterMethod, setterMethod,
                mappingKey, cacheMappingKey, prefsName, prefKey,
                defaultValue, defaultIntValue, offIntValue,
                requireNonBlank(gateKey, "gateKey"), gateDefault, false);
    }

    public NativeConfigBinding withStaticCache(String cacheSpec) {
        if (kind != Kind.SHARED_PREFS_BOOL && kind != Kind.SHARED_PREFS_INT_DISABLE) {
            throw new IllegalStateException(
                    "withStaticCache is only valid for SHARED_PREFS_BOOL and SHARED_PREFS_INT_DISABLE bindings");
        }
        return new NativeConfigBinding(
                kind, className, getterMethod, setterMethod,
                mappingKey, requireNonBlank(cacheSpec, "cacheSpec"), prefsName, prefKey,
                defaultValue, defaultIntValue, offIntValue, gateKey, gateDefault, inverted);
    }

    public NativeConfigBinding inverted() {
        if (!supportsEnable()) {
            throw new IllegalStateException("inverted() requires a binding that supports enabling");
        }
        if (gateKey != null) {
            throw new IllegalStateException("inverted() cannot be combined with gateKey");
        }
        return new NativeConfigBinding(
                kind, className, getterMethod, setterMethod,
                mappingKey, cacheMappingKey, prefsName, prefKey,
                defaultValue, defaultIntValue, offIntValue, gateKey, gateDefault, !inverted);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof NativeConfigBinding)) return false;
        NativeConfigBinding that = (NativeConfigBinding) o;
        return defaultValue == that.defaultValue
                && defaultIntValue == that.defaultIntValue
                && offIntValue == that.offIntValue
                && gateDefault == that.gateDefault
                && inverted == that.inverted
                && kind == that.kind
                && Objects.equals(className, that.className)
                && Objects.equals(getterMethod, that.getterMethod)
                && Objects.equals(setterMethod, that.setterMethod)
                && Objects.equals(mappingKey, that.mappingKey)
                && Objects.equals(cacheMappingKey, that.cacheMappingKey)
                && Objects.equals(prefsName, that.prefsName)
                && Objects.equals(prefKey, that.prefKey)
                && Objects.equals(gateKey, that.gateKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                kind, className, getterMethod, setterMethod,
                mappingKey, cacheMappingKey, prefsName, prefKey,
                defaultValue, defaultIntValue, offIntValue, gateKey, gateDefault, inverted);
    }
}
