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

/** 後退成立後に発動位置へ連撃を残す型付き宣言。 */
public final class MirageRetreatProgram {
    public static final String ID = "swordmaster_mirage_retreat";
    public static final String HOOK = "compileMirageRetreat";
    public record Echo(double height, double trailSpacing, int stepsPerTurn, int ringPoints) {}
    public record Sound(float volume, float pitch) {}
    public record Plan(double movement, double radius, int limit, double damage, int count, int interval, Echo echo, Sound sound) {}

    private final Echo echo;
    private final Sound sound;

    private MirageRetreatProgram(Echo echo, Sound sound) {
        this.echo = echo;
        this.sound = sound;
    }

    public static MirageRetreatProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "echo", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "retreatThenAnchoredEcho");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var p = object(root.get("parameters"), "movement", "radius", "limit", "damage", "count", "interval");
            symbol(p, "movement", "range");
            symbol(p, "radius", "radius");
            symbol(p, "limit", "maxTargets");
            symbol(p, "damage", "damageRatio");
            symbol(p, "count", "hitCount");
            symbol(p, "interval", "intervalTicks");
            var e = object(root.get("echo"), "height", "trailSpacing", "stepsPerTurn", "ringPoints");
            var s = object(root.get("sound"), "volume", "pitch");
            return new MirageRetreatProgram(new Echo(number(e, "height", 0, 3), number(e, "trailSpacing", .1, 2),
                    integer(e, "stepsPerTurn", 1, 12), integer(e, "ringPoints", 3, 64)),
                    new Sound((float) number(s, "volume", 0, 2), (float) number(s, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("ミラージュリトリート宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "range", 4), positive(params, "radius", 2.8),
                positiveInt(params, "maxTargets", 5), positive(params, "damageRatio", 1.35),
                positiveInt(params, "hitCount", 3), positiveInt(params, "intervalTicks", 4), echo, sound);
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
        return new IOException("ミラージュリトリート宣言の項目が不正です: " + field);
    }
}
