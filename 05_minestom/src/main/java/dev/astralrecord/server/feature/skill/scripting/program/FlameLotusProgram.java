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

/** 発動位置に固定する火属性多段攻撃の型付き宣言。 */
public final class FlameLotusProgram {
    public static final String ID = "swordmaster_flame_lotus";
    public static final String HOOK = "compileFlameLotus";
    public record Rings(double centerHeight, int openingPoints, int pulsePoints, double pulseHeight, double heightStep) {}
    public record Sound(float volume, float basePitch, float pitchStep) {}
    public record Plan(double radius, int limit, double damage, int count, int interval,
                       double conditionChance, int conditionTicks, Rings rings, Sound sound) {}

    private final Rings rings;
    private final Sound sound;

    private FlameLotusProgram(Rings rings, Sound sound) {
        this.rings = rings;
        this.sound = sound;
    }

    public static FlameLotusProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "pulse", "condition", "rings", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "anchoredBurningPulses");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var pulse = object(root.get("pulse"), "radius", "limit", "damage", "count", "interval");
            symbol(pulse, "radius", "radius");
            symbol(pulse, "limit", "maxTargets");
            symbol(pulse, "damage", "damageRatio");
            symbol(pulse, "count", "hitCount");
            symbol(pulse, "interval", "intervalTicks");
            var condition = object(root.get("condition"), "type", "chance", "duration");
            symbol(condition, "type", "BURNING");
            symbol(condition, "chance", "conditionChance");
            symbol(condition, "duration", "conditionTicks");
            var rings = object(root.get("rings"), "centerHeight", "openingPoints", "pulsePoints", "pulseHeight", "heightStep");
            var sound = object(root.get("sound"), "volume", "basePitch", "pitchStep");
            return new FlameLotusProgram(new Rings(number(rings, "centerHeight", 0, 3), points(rings, "openingPoints"),
                    points(rings, "pulsePoints"), number(rings, "pulseHeight", 0, 3), number(rings, "heightStep", 0, 1)),
                    new Sound((float) number(sound, "volume", 0, 2), (float) number(sound, "basePitch", .5, 2),
                            (float) number(sound, "pitchStep", 0, 1)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("フレイムロータス宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "radius", 4), positiveInt(params, "maxTargets", 6),
                positive(params, "damageRatio", 1.6), positiveInt(params, "hitCount", 3),
                positiveInt(params, "intervalTicks", 6), positive(params, "conditionChance", 50),
                positiveInt(params, "conditionTicks", 80), rings, sound);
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

    private static int points(JsonObject object, String key) throws IOException {
        double count = number(object, key, 3, 64);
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
        return new IOException("フレイムロータス宣言の項目が不正です: " + field);
    }
}
