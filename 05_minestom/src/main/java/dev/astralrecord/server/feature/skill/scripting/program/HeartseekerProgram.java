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

/** 最初の可視対象に対する即時刺突と撃破回復の型付き宣言。 */
public final class HeartseekerProgram {
    public static final String ID = "swordmaster_heartseeker";
    public static final String HOOK = "compileHeartseeker";
    public record Impact(double height, double spacing, float volume, float pitch) {}
    public record Plan(double range, double padding, double damage, double threshold, double multiplier,
                       double healRatio, Impact impact) {}

    private final Impact impact;

    private HeartseekerProgram(Impact impact) {
        this.impact = impact;
    }

    public static HeartseekerProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "strike", "heal", "impact");
            number(root, "version", 1, 1);
            symbol(root, "operation", "nearestVisibleExecute");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var strike = object(root.get("strike"), "range", "padding", "damage", "threshold", "multiplier");
            symbol(strike, "range", "range");
            symbol(strike, "padding", "hitRadius");
            symbol(strike, "damage", "damageRatio");
            symbol(strike, "threshold", "executeThreshold");
            symbol(strike, "multiplier", "executeMultiplier");
            var heal = object(root.get("heal"), "trigger", "ratio");
            symbol(heal, "trigger", "directDefeat");
            symbol(heal, "ratio", "healHpRatio");
            var impact = object(root.get("impact"), "height", "trailSpacing", "volume", "pitch");
            return new HeartseekerProgram(new Impact(number(impact, "height", 0, 3), number(impact, "trailSpacing", .1, 2),
                    (float) number(impact, "volume", 0, 2), (float) number(impact, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("断命剣宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "range", 6), positive(params, "hitRadius", .8),
                positive(params, "damageRatio", 5.2), Math.min(1, positive(params, "executeThreshold", .35)),
                positive(params, "executeMultiplier", 1.5), Math.min(1, positive(params, "healHpRatio", .04)), impact);
    }

    private static double positive(JsonObject params, String key, double fallback) {
        if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value) && value > 0) return value;
        }
        return fallback;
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
        return new IOException("断命剣宣言の項目が不正です: " + field);
    }
}
