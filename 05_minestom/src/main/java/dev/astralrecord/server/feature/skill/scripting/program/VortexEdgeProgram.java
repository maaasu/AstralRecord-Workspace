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

/** 即時の球形攻撃と生存対象の引き寄せを定義する型付き宣言。 */
public final class VortexEdgeProgram {
    public static final String ID = "swordmaster_vortex_edge";
    public static final String HOOK = "compileVortexEdge";
    public record Pull(double cap, double convergence, double lift, double trailSpacing) {}
    public record Vortex(double centerHeight, int arms, int intervals, double turns, double taper, double lift, int ringPoints) {}
    public record Sound(float volume, float pitch) {}
    public record Plan(double radius, int limit, double damage, double strength, double stop, Pull pull, Vortex vortex, Sound sound) {}

    private final Pull pull;
    private final Vortex vortex;
    private final Sound sound;

    private VortexEdgeProgram(Pull pull, Vortex vortex, Sound sound) {
        this.pull = pull;
        this.vortex = vortex;
        this.sound = sound;
    }

    public static VortexEdgeProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "pull", "vortex", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "damageThenPullSurvivors");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var params = object(root.get("parameters"), "radius", "limit", "damage", "pull", "stop");
            symbol(params, "radius", "radius");
            symbol(params, "limit", "maxTargets");
            symbol(params, "damage", "damageRatio");
            symbol(params, "pull", "pullStrength");
            symbol(params, "stop", "stopDistance");
            var p = object(root.get("pull"), "cap", "convergence", "lift", "trailSpacing");
            var v = object(root.get("vortex"), "centerHeight", "arms", "intervals", "turns", "taper", "lift", "ringPoints");
            var s = object(root.get("sound"), "volume", "pitch");
            return new VortexEdgeProgram(new Pull(number(p, "cap", .01, 1.5), number(p, "convergence", .01, 1.5),
                    number(p, "lift", 0, 1), number(p, "trailSpacing", .1, 2)), new Vortex(number(v, "centerHeight", 0, 3),
                    integer(v, "arms", 1, 8), integer(v, "intervals", 1, 30), number(v, "turns", .01, 4),
                    number(v, "taper", 0, 1), number(v, "lift", 0, 3), integer(v, "ringPoints", 3, 64)),
                    new Sound((float) number(s, "volume", 0, 2), (float) number(s, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("ヴォルテックスエッジ宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "radius", 5), positiveInt(params, "maxTargets", 6),
                positive(params, "damageRatio", 3.2), Math.min(pull.cap, positive(params, "pullStrength", .85)),
                positive(params, "stopDistance", 1.6), pull, vortex, sound);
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
        return new IOException("ヴォルテックスエッジ宣言の項目が不正です: " + field);
    }
}
