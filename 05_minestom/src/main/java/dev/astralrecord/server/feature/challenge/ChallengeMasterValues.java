package dev.astralrecord.server.feature.challenge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

public final class ChallengeMasterValues {
    private ChallengeMasterValues() {}

    public static JsonElement value(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() ? null : element;
    }

    public static JsonObject object(JsonObject object, String key) {
        var element = value(object, key);
        return element == null ? new JsonObject() : element.getAsJsonObject();
    }

    public static JsonArray array(JsonObject object, String key) {
        var element = value(object, key);
        return element == null ? new JsonArray() : element.getAsJsonArray();
    }

    public static String text(JsonObject object, String key) {
        return text(object.get(key), key);
    }

    public static String text(JsonElement element, String field) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()
                || element.getAsString().isBlank()) {
            throw new IllegalArgumentException(field + " は空でない文字列が必要です");
        }
        return element.getAsString();
    }

    public static String ref(JsonElement value, String type) {
        if (value instanceof JsonObject object) value = object.get("ref");
        String id = text(value, type);
        if (id.startsWith(type + ":")) id = id.substring(type.length() + 1);
        if (!id.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException(type + " のIDが不正です: " + id);
        return id;
    }

    public static double number(JsonObject object, String key) {
        var element = value(object, key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(key + " は数値が必要です");
        }
        double number = element.getAsDouble();
        if (!Double.isFinite(number)) throw new IllegalArgumentException(key + " は有限の数値が必要です");
        return number;
    }

    public static double number(JsonObject object, String key, double fallback) {
        return value(object, key) == null ? fallback : number(object, key);
    }

    public static int integer(JsonObject object, String key, int fallback) {
        if (value(object, key) == null) return fallback;
        double number = number(object, key);
        if (number != (int) number) throw new IllegalArgumentException(key + " は整数が必要です");
        return (int) number;
    }

    public static void requireV1(JsonObject object) {
        if (integer(object, "schemaVersion", 0) != 1) {
            throw new IllegalArgumentException("挑戦マスターの schemaVersion が不正です");
        }
    }
}
