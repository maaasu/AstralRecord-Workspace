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

/** シールドインパクトの演出計画と、既存RESTパラメータを結び付ける検証済み宣言。 */
public record ShieldImpactProgram(Keys keys, Flash flash, Debuff debuff, Sounds sounds) {
    public static final String ID = "paladin_shield_impact";
    public static final String HOOK = "compileShieldImpact";

    public record Keys(String radius, String damage, String reduction, String duration) {}
    public record Flash(double height, double ringHeight, int rings, int ringBasePoints, int ringStepPoints) {}
    public record Debuff(double top, double bottom, double spacing) {}
    public record Sounds(float strikeVolume, float strikePitch, float shieldVolume, float shieldPitch) {}

    public static ShieldImpactProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "keys", "flash", "debuff", "sounds");
            number(root, "version", 1, 1);
            symbol(root, "operation", "shieldImpactDefenseDown");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var keys = object(root.get("keys"), "radius", "damage", "reduction", "duration");
            symbol(keys, "radius", "radius");
            symbol(keys, "damage", "damageRatio");
            symbol(keys, "reduction", "defenseReductionRatio");
            symbol(keys, "duration", "defenseDebuffDurationTicks");
            var flash = object(root.get("flash"), "height", "ringHeight", "rings", "ringBasePoints", "ringStepPoints");
            var debuff = object(root.get("debuff"), "top", "bottom", "spacing");
            var sounds = object(root.get("sounds"), "strikeVolume", "strikePitch", "shieldVolume", "shieldPitch");
            double top = number(debuff, "top", -3, 3);
            double bottom = number(debuff, "bottom", -3, 3);
            if (top <= bottom) throw invalid("防御低下の演出方向");
            return new ShieldImpactProgram(new Keys("radius", "damageRatio", "defenseReductionRatio", "defenseDebuffDurationTicks"),
                    new Flash(number(flash, "height", -3, 3), number(flash, "ringHeight", -3, 3),
                            integer(flash, "rings", 1, 8), integer(flash, "ringBasePoints", 3, 24),
                            integer(flash, "ringStepPoints", 0, 8)),
                    new Debuff(top, bottom, number(debuff, "spacing", .1, 2)),
                    new Sounds((float) number(sounds, "strikeVolume", 0, 2), (float) number(sounds, "strikePitch", .5, 2),
                            (float) number(sounds, "shieldVolume", 0, 2), (float) number(sounds, "shieldPitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("シールドインパクト宣言を読み取れません", bad);
        }
    }

    private static int integer(JsonObject object, String key, int lower, int upper) throws IOException {
        double count = number(object, key, lower, upper);
        if (count != Math.rint(count)) throw invalid(key);
        return (int) count;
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
        return new IOException("シールドインパクト宣言の項目が不正です: " + field);
    }
}
