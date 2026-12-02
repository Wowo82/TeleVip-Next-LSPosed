package com.magiii.televipnext.Configs;

import java.util.Objects;

/**
 * Immutable descriptor specifying how TeleVip Next can read and update
 * a client's native boolean setting counterpart (in-memory cache + disk).
 */
public final class NativeConfigBinding {

    public enum Kind {
        STATIC_ACCESSOR,
        ACCOUNT_STATIC_ACCESSOR,
        NEKO_CONFIG_ITEM,
        CHERRYGRAM_DELEGATE,
        SHARED_PREFS_BOOL,
        INU_CONFIG_ITEM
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

    public static NativeConfigBinding staticAccessor(
            String className, String getterMethod, String setterMethod) {
        return new NativeConfigBinding(
                Kind.STATIC_ACCESSOR,
                requireNonBlank(className, "className"),
                requireNonBlank(getterMethod, "getterMethod"),
                requireNonBlank(setterMethod, "setterMethod"),
                null, null, null, null, false, null, false, false);
    }

    public static NativeConfigBinding accountStaticAccessor(
            String className, String getterMethod, String setterMethod) {
        return new NativeConfigBinding(
                Kind.ACCOUNT_STATIC_ACCESSOR,
                requireNonBlank(className, "className"),
                requireNonBlank(getterMethod, "getterMethod"),
                requireNonBlank(setterMethod, "setterMethod"),
                null, null, null, null, false, null, false, false);
    }

    public static NativeConfigBinding nekoConfigItem(String configClassName, String prefKey) {
        return new NativeConfigBinding(
                Kind.NEKO_CONFIG_ITEM,
                requireNonBlank(configClassName, "configClassName"),
                null, null, null, null, null,
                requireNonBlank(prefKey, "prefKey"),
                false, null, false, false);
    }

    public static NativeConfigBinding cherrygramDelegate(String mappingKey) {
        return new NativeConfigBinding(
                Kind.CHERRYGRAM_DELEGATE, null, null, null,
                requireNonBlank(mappingKey, "mappingKey"),
                null, null, null, false, null, false, false);
    }

    public static NativeConfigBinding sharedPrefsBool(
            String prefsName, String prefKey, boolean defaultValue) {
        return new NativeConfigBinding(
                Kind.SHARED_PREFS_BOOL, null, null, null,
                null, null,
                requireNonBlank(prefsName, "prefsName"),
                requireNonBlank(prefKey, "prefKey"),
                defaultValue, null, false, false);
    }

    public static NativeConfigBinding inuConfigItem(String configClassName, String prefKey) {
        return new NativeConfigBinding(
                Kind.INU_CONFIG_ITEM,
                requireNonBlank(configClassName, "configClassName"),
                null, null, null, null, null,
                requireNonBlank(prefKey, "prefKey"),
                false, null, false, false);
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
                defaultValue, requireNonBlank(gateKey, "gateKey"), gateDefault, false);
    }

    public NativeConfigBinding withStaticCache(String cacheSpec) {
        if (kind != Kind.SHARED_PREFS_BOOL) {
            throw new IllegalStateException("withStaticCache is only valid for SHARED_PREFS_BOOL bindings");
        }
        return new NativeConfigBinding(
                kind, className, getterMethod, setterMethod,
                mappingKey, requireNonBlank(cacheSpec, "cacheSpec"), prefsName, prefKey,
                defaultValue, gateKey, gateDefault, inverted);
    }

    public NativeConfigBinding inverted() {
        if (gateKey != null) {
            throw new IllegalStateException("inverted() cannot be combined with gateKey");
        }
        return new NativeConfigBinding(
                kind, className, getterMethod, setterMethod,
                mappingKey, cacheMappingKey, prefsName, prefKey,
                defaultValue, gateKey, gateDefault, !inverted);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof NativeConfigBinding)) return false;
        NativeConfigBinding that = (NativeConfigBinding) o;
        return defaultValue == that.defaultValue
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
                defaultValue, gateKey, gateDefault, inverted);
    }
}
