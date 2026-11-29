package com.magiii.televipnext.settings.ui;

import com.magiii.televipnext.Configs.ConfigItem;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Tracks baseline values of {@link ConfigItem#isRestartRequired()} settings during a Settings
 * session so exiting Settings prompts to restart only when a restart-required setting changed.
 */
public final class RestartChangeTracker {

    private final Map<String, Object> baselineValues = new HashMap<>();

    public void captureBaseline(List<ConfigItem> items) {
        baselineValues.clear();
        recordItems(items);
    }

    public boolean hasPendingChanges(List<ConfigItem> items) {
        return hasChangedItem(items);
    }

    private void recordItems(List<ConfigItem> items) {
        if (items == null) return;
        for (ConfigItem item : items) {
            if (item == null) continue;
            if (item.isRestartRequired() && item.getKey() != null) {
                Object val = readValue(item);
                if (val != null) {
                    baselineValues.put(item.getKey(), val);
                }
            }
            recordItems(item.getChildren());
        }
    }

    private boolean hasChangedItem(List<ConfigItem> items) {
        if (items == null) return false;
        for (ConfigItem item : items) {
            if (item == null) continue;
            if (item.isRestartRequired() && !item.isNativeBuiltIn() && item.getKey() != null) {
                Object val = readValue(item);
                if (val != null && baselineValues.containsKey(item.getKey())
                        && !Objects.equals(baselineValues.get(item.getKey()), val)) {
                    return true;
                }
            }
            if (hasChangedItem(item.getChildren())) {
                return true;
            }
        }
        return false;
    }

    private static Object readValue(ConfigItem item) {
        int type = item.getType();
        if (type == ConfigItem.SWITCH) {
            return Boolean.valueOf(item.isEnable());
        } else if (type == ConfigItem.TEXT) {
            return Integer.valueOf(item.getIntValue());
        }
        return null;
    }
}
