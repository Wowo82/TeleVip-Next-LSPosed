package com.magiii.televipnext.obfuscate.struct;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.Map;

public class ClientObfuscationData {

    private final Map<String, String> classMap = new HashMap<>();
    private final Map<String, String> fieldMap = new HashMap<>();
    private final Map<String, String> methodMap = new HashMap<>();
    private final Map<String, String> methodAliasMap = new HashMap<>();
    private final Map<String, String> tlDiscriminatorMap = new HashMap<>();

    public static ClientObfuscationData parse(String clientJson, String clientAliasJson) {
        if (clientJson == null || clientJson.trim().isEmpty()) {
            return null;
        }
        ClientObfuscationData data = new ClientObfuscationData();
        try {
            JsonElement rootEl = JsonParser.parseString(clientJson);
            if (!rootEl.isJsonObject()) {
                return null;
            }
            JsonObject root = rootEl.getAsJsonObject();
            data.parseKeyValueArray(optArray(root, "classes"), "r", data.classMap);
            data.parseMembers(optArray(root, "fields"), data.fieldMap);
            data.parseMembers(optArray(root, "methods"), data.methodMap);
            data.parseKeyValueArray(optArray(root, "tlDiscriminators"), "d", data.tlDiscriminatorMap);
            if (clientAliasJson != null && !clientAliasJson.trim().isEmpty()) {
                JsonElement aliasEl = JsonParser.parseString(clientAliasJson);
                if (aliasEl.isJsonObject()) {
                    JsonObject aliasRoot = aliasEl.getAsJsonObject();
                    JsonElement ma = aliasRoot.get("methodAlias");
                    if (ma != null && ma.isJsonObject()) {
                        data.parseMethodAlias(ma.getAsJsonObject());
                    }
                }
            }
            return data;
        } catch (Throwable t) {
            t.printStackTrace();
            return null;
        }
    }

    private static JsonArray optArray(JsonObject root, String key) {
        JsonElement el = root.get(key);
        return (el != null && el.isJsonArray()) ? el.getAsJsonArray() : null;
    }

    private static String optString(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString())
                ? el.getAsString()
                : null;
    }

    private void parseKeyValueArray(JsonArray arr, String valueKey, Map<String, String> target) {
        if (arr == null) return;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            String original = optString(o, "o");
            String value = optString(o, valueKey);
            if (original != null && value != null) {
                target.put(original, value);
            }
        }
    }

    private void parseMembers(JsonArray arr, Map<String, String> target) {
        if (arr == null) return;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            String className = optString(o, "c");
            String original = optString(o, "o");
            String resolved = optString(o, "r");
            if (className != null && original != null && resolved != null) {
                target.put(className + "#" + original, resolved);
            }
        }
    }

    private void parseMethodAlias(JsonObject obj) {
        if (obj == null) return;
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            JsonElement val = entry.getValue();
            if (val != null && val.isJsonPrimitive() && val.getAsJsonPrimitive().isString()) {
                methodAliasMap.put(entry.getKey(), val.getAsString());
            }
        }
    }

    public String resolveClass(String original) {
        return classMap.getOrDefault(original, original);
    }

    public String resolveField(String className, String original) {
        return fieldMap.getOrDefault(className + "#" + original, original);
    }

    public String resolveMethod(String className, String original) {
        String aliased = methodAliasMap.getOrDefault(className + "#" + original, original);
        return methodMap.getOrDefault(className + "#" + aliased, aliased);
    }

    /** Returns {@code fieldName:intValue} for R8-merged TL classes, or {@code null} if unmerged. */
    public String resolveTlDiscriminator(String originalClass) {
        return tlDiscriminatorMap.get(originalClass);
    }

    public int getClassCount() {
        return classMap.size();
    }

    public int getMethodCount() {
        return methodMap.size();
    }

    public int getFieldCount() {
        return fieldMap.size();
    }

    public int getTlDiscriminatorCount() {
        return tlDiscriminatorMap.size();
    }
}