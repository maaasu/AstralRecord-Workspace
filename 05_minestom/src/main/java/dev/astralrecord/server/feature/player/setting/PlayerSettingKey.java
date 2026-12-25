package dev.astralrecord.server.feature.player.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Locale;

public enum PlayerSettingKey {
    DAMAGE_LOG_DISPLAY(true),
    DAMAGE_NUMBER_SIZE("NORMAL", List.of("SMALL", "NORMAL", "LARGE"), List.of("小", "標準", "大")),
    DAMAGE_LOG_MESSAGE(false),
    PARTICLE_DENSITY("NORMAL", List.of("OFF", "VERY_LOW", "LOW", "NORMAL", "HIGH", "VERY_HIGH"), List.of("非表示", "とても少ない", "少ない", "標準", "多い", "とても多い")),
    DROP_LOG_DISPLAY(true),
    DEFEAT_LOG_DISPLAY("DROP", List.of("DROP", "ALL", "RARE", "OFF"), List.of("ドロップ時", "すべて", "レアのみ", "非表示")),
    TEMP_DROP_DISPLAY(true),
    TEMP_BLOCK_DISPLAY(true),
    PERFORMANCE_INFO_DISPLAY(false),
    MSPT_DISPLAY(false),
    PING_DISPLAY(false),
    WORLD_NAME_DISPLAY(true),
    AREA_NAME_DISPLAY(true),
    ACTION_RING_COOLDOWN_DISPLAY(true),
    ACTION_RING_COOLDOWN_CENTER_DISPLAY(false),
    ACTION_RING_COOLDOWN_CENTER_OPACITY(40, 0, 100),
    DODGE_CHARGE_DISPLAY(true),
    EQUIPPED_SKILL_COOLDOWN_DISPLAY(true),
    GUIDE_DISPLAY(true),
    QUEST_HUD_DISPLAY(true),
    COMBAT_DPS_DISPLAY(true),
    AUTO_SAVE_MESSAGE(false),
    GUIDE_REMINDER(true),
    BUFF_SIDEBAR_DISPLAY(false),
    NIGHT_VISION(false),
    RANDOM_STATUS_RANGE_DISPLAY(false),
    ARMOR_DISPLAY(true),
    ACTION_RING_HOLD_SELECT(false),
    SKILL_TREE_COMPACT_DISPLAY(false),
    ADVENTURE_RECORD_SUPER_MODE(false),
    SPAWNER_VISUAL_MODE("NORMAL", List.of("NORMAL", "LIGHT", "OFF"), List.of("通常", "軽量", "非表示")),
    ATTACK_TELEGRAPH_DISPLAY(true),
    ACTION_RING_OPACITY(100, 0, 100),
    SKILL_CAST_TIME_OPACITY(100, 0, 100),
    SKILL_ACTIVATION_NAME_OPACITY(100, 0, 100),
    SERVER_RECORD_RETURN("{}", List.of(), List.of()),
    BUILDER_SESSION("{}", List.of(), List.of()),
    LANGUAGE("ja", List.of("ja", "en"), List.of("日本語", "English"));

    private final String initial;
    private final List<String> choices;
    private final List<String> labels;
    private final int minValue;
    private final int maxValue;

    PlayerSettingKey(boolean initial) {
        this(initial ? "ON" : "OFF", List.of("ON", "OFF"), List.of("ON", "OFF"), 0, -1);
    }

    PlayerSettingKey(int initial, int minValue, int maxValue) {
        this(String.valueOf(initial),
                List.of("0", "10", "20", "30", "40", "50", "60", "70", "80", "90", "100"),
                List.of("0%（非表示）", "10%", "20%", "30%", "40%", "50%", "60%", "70%", "80%", "90%", "100%"),
                minValue, maxValue);
    }

    PlayerSettingKey(String initial, List<String> choices, List<String> labels) {
        this(initial, choices, labels, 0, -1);
    }

    PlayerSettingKey(String initial, List<String> choices, List<String> labels, int minValue, int maxValue) {
        this.initial = initial;
        this.choices = choices;
        this.labels = labels;
        this.minValue = minValue;
        this.maxValue = maxValue;
    }

    public String initial() { return initial; }
    public List<String> choices() { return choices; }
    /** @return 0〜100% の連続整数範囲で表す項目なら true */
    public boolean isPercentage() { return maxValue >= minValue; }
    public int minValue() { return minValue; }
    public int maxValue() { return maxValue; }

    public String label(String value) {
        if (isPercentage()) {
            String parsed = parse(value);
            String shown = parsed == null ? initial : parsed;
            return "0".equals(shown) ? "0%（非表示）" : shown + "%";
        }
        int idx = choices.indexOf(value);
        return idx >= 0 ? labels.get(idx) : value;
    }

    public String next(String value) {
        if (isPercentage()) {
            int current = parseIntOrDefault(value);
            int snapped = ((current + 9) / 10) * 10;
            int next = snapped <= minValue ? maxValue : Math.max(minValue, snapped - 10);
            return String.valueOf(next);
        }
        return choices.get((choices.indexOf(value) + 1) % choices.size());
    }

    /** @return 選択肢が ON と OFF の 2 つだけの項目なら true */
    public boolean onOff() {
        return choices.size() == 2 && choices.contains("ON") && choices.contains("OFF");
    }

    public String previous(String value) {
        if (isPercentage()) {
            int current = parseIntOrDefault(value);
            int snapped = (current / 10) * 10;
            int prev = snapped >= maxValue ? minValue : Math.min(maxValue, snapped + 10);
            return String.valueOf(prev);
        }
        return choices.get((choices.indexOf(value) + choices.size() - 1) % choices.size());
    }

    public int parseIntOrDefault(String value) {
        String parsed = value == null ? null : parse(value);
        try {
            return Integer.parseInt(parsed == null ? initial : parsed);
        } catch (NumberFormatException ignored) {
            return Math.max(minValue, 0);
        }
    }
    public String messageKey() { return "setting_" + name().toLowerCase(Locale.ROOT); }

    public static PlayerSettingKey find(String input) {
        if (input == null || input.isBlank()) return null;
        try { return valueOf(normalize(input)); }
        catch (IllegalArgumentException unknown) { return null; }
    }

    private static String normalize(String input) {
        return input.trim().replace('-', '_').toUpperCase(Locale.ROOT);
    }

    private boolean isToggle() {
        return choices.size() == 2 && choices.contains("ON") && choices.contains("OFF");
    }

    public String parse(String input) {
        if (input == null) return null;
        if (isPercentage()) {
            String trimmed = input.trim();
            if (trimmed.endsWith("%")) trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
            if (trimmed.isEmpty()) return null;
            try {
                double raw = Double.parseDouble(trimmed);
                if (!Double.isFinite(raw)) return null;
                long rounded = Math.round(raw);
                if (rounded < minValue || rounded > maxValue) return null;
                return String.valueOf(rounded);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        String normalized = this == LANGUAGE ? input.trim().toLowerCase(Locale.ROOT) : normalize(input);
        if (isToggle()) {
            if (normalized.equals("TRUE")) return "ON";
            if (normalized.equals("FALSE")) return "OFF";
        }
        return choices.contains(normalized) ? normalized : null;
    }

    String decode(String json) {
        if (this == SERVER_RECORD_RETURN || this == BUILDER_SESSION) return json;
        JsonElement value = JsonParser.parseString(json);
        if (value instanceof JsonObject wrapper)
            value = this != LANGUAGE && wrapper.has("enabled") ? wrapper.get("enabled") : wrapper.get("value");
        String parsed = value != null && value.isJsonPrimitive() ? parse(value.getAsString()) : null;
        return parsed == null ? initial : parsed;
    }

    String encode(String value) {
        if (this == SERVER_RECORD_RETURN || this == BUILDER_SESSION) return value;
        JsonObject wrapper = new JsonObject();
        if (isToggle()) wrapper.addProperty("enabled", "ON".equals(value));
        else wrapper.addProperty("value", value);
        return wrapper.toString();
    }

    public boolean bedrockAvailable() {
        return switch (this) {
            case ACTION_RING_COOLDOWN_DISPLAY, ACTION_RING_COOLDOWN_CENTER_DISPLAY,
                    ACTION_RING_COOLDOWN_CENTER_OPACITY, ACTION_RING_OPACITY,
                    EQUIPPED_SKILL_COOLDOWN_DISPLAY, DODGE_CHARGE_DISPLAY, WORLD_NAME_DISPLAY,
                    AREA_NAME_DISPLAY, MSPT_DISPLAY, PING_DISPLAY, PERFORMANCE_INFO_DISPLAY -> false;
            default -> true;
        };
    }
}
