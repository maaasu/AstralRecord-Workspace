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

/** 即時の氷撃と、感電済みの敵に対する追撃の型付き宣言。 */
public final class FrostBloomProgram {
    public static final String ID = "swordmaster_frost_bloom";
    public static final String HOOK = "compileFrostBloom";
    public record Bloom(double height, int points, float volume, float pitch) {}
    public record Bonus(double radius, int points) {}
    public record Plan(double radius, int limit, double damage, double bonusDamage, double conditionChance,
                       int conditionTicks, Bloom bloom, Bonus bonus) {}

    private final Bloom bloom;
    private final Bonus bonus;

    private FrostBloomProgram(Bloom bloom, Bonus bonus) {
        this.bloom = bloom;
        this.bonus = bonus;
    }

    public static FrostBloomProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "strike", "condition", "bloom", "bonus");
            number(root, "version", 1, 1);
            symbol(root, "operation", "instantFrostAndShockBurst");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var strike = object(root.get("strike"), "radius", "limit", "damage", "bonus");
            symbol(strike, "radius", "radius");
            symbol(strike, "limit", "maxTargets");
            symbol(strike, "damage", "damageRatio");
            symbol(strike, "bonus", "shockBonusRatio");
            var condition = object(root.get("condition"), "apply", "trigger", "chance", "duration");
            symbol(condition, "apply", "CHILLED");
            symbol(condition, "trigger", "SHOCKED");
            symbol(condition, "chance", "conditionChance");
            symbol(condition, "duration", "conditionTicks");
            var b = object(root.get("bloom"), "height", "points", "volume", "pitch");
            var a = object(root.get("bonus"), "radius", "points");
            return new FrostBloomProgram(new Bloom(number(b, "height", 0, 3), points(b),
                    (float) number(b, "volume", 0, 2), (float) number(b, "pitch", .5, 2)),
                    new Bonus(number(a, "radius", .01, 8), points(a)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("フロストブルーム宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "radius", 4.5), positiveInt(params, "maxTargets", 6),
                positive(params, "damageRatio", 3.2), positive(params, "shockBonusRatio", 1.6),
                positive(params, "conditionChance", 100), positiveInt(params, "conditionTicks", 60), bloom, bonus);
    }

    private static double positive(JsonObject params, String key, double fallback) {
        if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value) && value > 0) return value;
        }
        return fallback;
    }

    private static int positiveInt(JsonObject params, String key, int fallback) {
        double value = positive(params, key, fallback);
        return value >= 1 && value <= Integer.MAX_VALUE && value == Math.rint(value) ? (int) value : fallback;
    }

    private static int points(JsonObject object) throws IOException {
        double count = number(object, "points", 3, 64);
        if (count != Math.rint(count)) throw invalid("points");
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
        return new IOException("フロストブルーム宣言の項目が不正です: " + field);
    }
}
