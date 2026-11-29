package com.magiii.televipnext.Configs;

import java.util.List;

public class ConfigItem {

    public static final int HEADER = 0,
            SWITCH = 1,
            TEXT = 2,
            DIVIDER = 3,
            INFO = 4,
            EXPANDABLE_SWITCH = 5;

    private final int type;
    private String key;
    private String value;
    private boolean restartRequired;
    private boolean enable;
    private Runnable runnable;
    private List<ConfigItem> children;
    private NativeFeatureTarget nativeTarget;

    public ConfigItem(int type, String key, String value, boolean enable, Runnable runnable) {
        this.type = type;
        this.key = key;
        this.value = value;
        this.enable = enable;
        this.runnable = runnable;
    }

    public ConfigItem(int type, String key, boolean restartRequired, boolean enable, Runnable runnable) {
        this.type = type;
        this.key = key;
        this.restartRequired = restartRequired;
        this.enable = enable;
        this.runnable = runnable;
    }

    public ConfigItem(int type, String key, boolean enable, Runnable runnable) {
        this.type = type;
        this.key = key;
        this.enable = enable;
        this.runnable = runnable;
    }

    public ConfigItem(int type, String key, List<ConfigItem> children) {
        this.type = type;
        this.key = key;
        this.children = children;
        syncEnableFromChildren();
    }

    public ConfigItem(int type, String key) {
        this.type = type;
        this.key = key;
    }

    public ConfigItem(int type) {
        this.type = type;
    }

    public int getType() { return type; }
    public String getKey() { return key; }
    public String getValue() { return value; }

    public List<ConfigItem> getChildren() { return children; }

    public boolean hasNativeEquivalent() { return nativeTarget != null; }

    public boolean isNativeBuiltIn() {
        return nativeTarget != null && !ConfigManager.isAllowNativeClientFeatures();
    }

    public NativeFeatureTarget getNativeTarget() { return nativeTarget; }

    public ConfigItem setNativeTarget(NativeFeatureTarget target) {
        this.nativeTarget = target;
        return this;
    }

    public void syncEnableFromChildren() {
        if (children == null || type != EXPANDABLE_SWITCH) return;
        boolean any = false;
        for (ConfigItem child : children) {
            if (child != null && child.getType() == SWITCH && !child.isNativeBuiltIn() && child.isEnable()) {
                any = true;
                break;
            }
        }
        this.enable = any;
    }

    public int getActiveSwitchChildCount() {
        if (children == null) return 0;
        int count = 0;
        for (ConfigItem child : children) {
            if (child != null && child.getType() == SWITCH && !child.isNativeBuiltIn()) {
                count++;
            }
        }
        return count;
    }

    public int getEnabledActiveSwitchChildCount() {
        if (children == null) return 0;
        int count = 0;
        for (ConfigItem child : children) {
            if (child != null && child.getType() == SWITCH && !child.isNativeBuiltIn() && child.isEnable()) {
                count++;
            }
        }
        return count;
    }

    public boolean isAllSwitchChildrenNative() {
        return areAllSwitchChildrenNative(true);
    }

    public boolean hasAllSwitchChildrenNativeEquivalent() {
        return areAllSwitchChildrenNative(false);
    }

    private boolean areAllSwitchChildrenNative(boolean activeLockOnly) {
        if (children == null) return false;
        int switchCount = 0;
        for (ConfigItem child : children) {
            if (child != null && child.getType() == SWITCH) {
                switchCount++;
                boolean isNative = activeLockOnly ? child.isNativeBuiltIn() : child.hasNativeEquivalent();
                if (!isNative) {
                    return false;
                }
            }
        }
        return switchCount > 0;
    }

    public NativeFeatureTarget getUnifiedNativeChildrenTarget() {
        return findUnifiedChildrenTarget(true);
    }

    public NativeFeatureTarget getUnifiedNativeEquivalentChildrenTarget() {
        return findUnifiedChildrenTarget(false);
    }

    private NativeFeatureTarget findUnifiedChildrenTarget(boolean activeLockOnly) {
        boolean selfNative = activeLockOnly ? isNativeBuiltIn() : hasNativeEquivalent();
        if (selfNative) {
            return nativeTarget;
        }
        boolean allChildrenNative = activeLockOnly
                ? isAllSwitchChildrenNative()
                : hasAllSwitchChildrenNativeEquivalent();
        if (!allChildrenNative || children == null) {
            return null;
        }
        NativeFeatureTarget unified = null;
        for (ConfigItem child : children) {
            if (child == null) continue;
            if (child.getType() == SWITCH) {
                NativeFeatureTarget childTarget = child.getNativeTarget();
                if (childTarget == null) return null;
                if (unified == null) {
                    unified = childTarget;
                } else if (!unified.hasSameDestination(childTarget)) {
                    return null;
                }
            } else {
                // Non-switch child (e.g. ClearDeletedMessages TEXT) must also share the same target to unify
                boolean childNative = activeLockOnly ? child.isNativeBuiltIn() : child.hasNativeEquivalent();
                if (!childNative || unified == null
                        || !unified.hasSameDestination(child.getNativeTarget())) {
                    return null;
                }
            }
        }
        return unified;
    }

    public boolean isEnable() {
        if (isNativeBuiltIn()) return false;
        return enable;
    }

    public boolean isRestartRequired() { return restartRequired; }

    public void setEnable(boolean value) {
        if (isNativeBuiltIn()) return;
        this.enable = value;
        ConfigPreferences.putBoolean(key, value);
    }

    public int getIntValue() {
        if (isNativeBuiltIn()) return 0;
        return ConfigPreferences.getInt(key + "Int");
    }

    public void setIntValue(int value) {
        if (isNativeBuiltIn()) return;
        ConfigPreferences.putInt(key + "Int", value);
    }

    public int getCustomCalendar() { return getIntValue(); }

    public void setCustomCalendar(int value) {
        setIntValue(value);
    }

    public void run() {
        if (isNativeBuiltIn()) return;
        if (runnable != null) runnable.run();
    }

}