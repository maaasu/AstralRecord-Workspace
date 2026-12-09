package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.Set;

/** 検証済みの直射値。通常矢の継承バフとは異なり、レベル補正で上書きしない。 */
public final class QuickShotProgram {
    public static final String ID = "adventurer_quick_shot";
    public static final String HOOK = "compileQuickShot";

    public record Values(double range, double speed, double padding, double damage, float volume, float pitch) {}
    private final Values values;

    private QuickShotProgram(Values values) {
        this.values = values;
    }

    public Values values() { return values; }

    public static QuickShotProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "shot", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "fixedSingleRangedShot");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var shot = object(root.get("shot"), "range", "speed", "padding", "damage");
            var sound = object(root.get("sound"), "volume", "pitch");
            return new QuickShotProgram(new Values(number(shot, "range", .000001, 128),
                    number(shot, "speed", .000001, 16), number(shot, "padding", .000001, 4),
                    number(shot, "damage", .000001, 100), (float) number(sound, "volume", 0, 2),
                    (float) number(sound, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("クイックショット宣言を読み取れません", bad);
        }
    }

    private static JsonObject object(JsonElement raw, String... fields) throws IOException {
        if (!(raw instanceof JsonObject value) || !value.keySet().equals(Set.of(fields))) throw invalid("項目名");
        return value;
    }

    private static void symbol(JsonObject object, String key, String expected) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(expected))
            throw invalid(key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber()) throw invalid(key);
        var number = raw.getAsBigDecimal();
        if (number.compareTo(BigDecimal.valueOf(low)) < 0 || number.compareTo(BigDecimal.valueOf(high)) > 0)
            throw invalid(key);
        return number.doubleValue();
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 4) throw invalid("階層");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var result = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (result.has(key)) throw invalid(key);
                    result.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield result;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw invalid("値");
        };
    }

    private static IOException invalid(String field) {
        return new IOException("クイックショット宣言の項目が不正です: " + field);
    }
}
