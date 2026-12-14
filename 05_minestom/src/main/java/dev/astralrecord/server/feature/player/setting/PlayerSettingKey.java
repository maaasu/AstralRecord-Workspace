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
    SERVER_RECORD_RETURN("{}", List.of(), List.of()),
    BUILDER_SESSION("{}", List.of(), List.of()),
    LANGUAGE("ja", List.of("ja", "en"), List.of("日本語", "English"));

    private final String initial;
    private final List<String> choices;
    private final List<String> labels;

    PlayerSettingKey(boolean initial) {
        this(initial ? "ON" : "OFF", List.of("ON", "OFF"), List.of("ON", "OFF"));
    }

    PlayerSettingKey(String initial, List<String> choices, List<String> labels) {
        this.initial = initial;
        this.choices = choices;
        this.labels = labels;
    }

    public String initial() { return initial; }
    public List<String> choices() { return choices; }
    public String label(String value) { return labels.get(choices.indexOf(value)); }
    public String next(String value) { return choices.get((choices.indexOf(value) + 1) % choices.size()); }
    /** @return 選択肢が ON と OFF の 2 つだけの項目なら true */
    public boolean onOff() {
        return choices.size() == 2 && choices.contains("ON") && choices.contains("OFF");
    }

    public String previous(String value) {
        return choices.get((choices.indexOf(value) + choices.size() - 1) % choices.size());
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
            case ACTION_RING_COOLDOWN_DISPLAY, EQUIPPED_SKILL_COOLDOWN_DISPLAY, DODGE_CHARGE_DISPLAY,
                    WORLD_NAME_DISPLAY, AREA_NAME_DISPLAY, MSPT_DISPLAY, PING_DISPLAY,
                    PERFORMANCE_INFO_DISPLAY -> false;
            default -> true;
        };
    }
}
