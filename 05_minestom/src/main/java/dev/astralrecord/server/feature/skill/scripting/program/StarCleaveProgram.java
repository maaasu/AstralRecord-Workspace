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

/** 最初の会心位置を固定して星を一度だけ起動する型付き宣言。 */
public final class StarCleaveProgram {
    public static final String ID = "swordmaster_star_cleave";
    public static final String HOOK = "compileStarCleave";
    public record Sound(float volume, float pitch) {}
    public record Burst(int delay, double anchorHeight, int rayCount, double tipHeight, double raySpacing, int ringPoints) {}
    public record Plan(double range, double angle, int limit, double damage, double burstRadius, double burstDamage,
                       Burst burst, Sound sound) {}

    private final Burst burst;
    private final Sound sound;

    private StarCleaveProgram(Burst burst, Sound sound) {
        this.burst = burst;
        this.sound = sound;
    }

    public static StarCleaveProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "strike", "burst", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "firstCriticalAnchoredBurst");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var strike = object(root.get("strike"), "range", "angle", "limit", "damage");
            symbol(strike, "range", "range");
            symbol(strike, "angle", "angle");
            symbol(strike, "limit", "maxTargets");
            symbol(strike, "damage", "damageRatio");
            var b = object(root.get("burst"), "radius", "damage", "trigger", "delay", "anchorHeight", "rayCount",
                    "tipHeight", "raySpacing", "ringPoints");
            symbol(b, "radius", "burstRadius");
            symbol(b, "damage", "burstRatio");
            symbol(b, "trigger", "firstCriticalOnly");
            var s = object(root.get("sound"), "volume", "pitch");
            return new StarCleaveProgram(new Burst(integer(b, "delay", 1, 120), number(b, "anchorHeight", 0, 3),
                    integer(b, "rayCount", 1, 32), number(b, "tipHeight", 0, 3),
                    number(b, "raySpacing", .1, 2), integer(b, "ringPoints", 3, 64)),
                    new Sound((float) number(s, "volume", 0, 2), (float) number(s, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("星砕き宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "range", 5), positive(params, "angle", 70),
                positiveInt(params, "maxTargets", 5), positive(params, "damageRatio", 3.8),
                positive(params, "burstRadius", 3), positive(params, "burstRatio", 1.4), burst, sound);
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

    private static int integer(JsonObject object, String key, int low, int high) throws IOException {
        double count = number(object, key, low, high);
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
        return new IOException("星砕き宣言の項目が不正です: " + field);
    }
}
