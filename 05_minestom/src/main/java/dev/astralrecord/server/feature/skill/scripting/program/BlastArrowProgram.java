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

/** 直射と継承の爆発を同じ発動時に型付き計画へ解決する。 */
public final class BlastArrowProgram {
    public static final String ID = "adventurer_blast_arrow";
    public static final String HOOK = "compileBlastArrow";

    private record Parameter(String key, double fallback) {
        public double resolve(JsonObject params) {
            if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double value = raw.getAsDouble();
                if (Double.isFinite(value) && value > 0) return value;
            }
            return fallback;
        }
    }

    public record Sound(float volume, float pitch) {}
    public record Explosion(double radius, double damage, int maxTargets) {}
    public record Presentation(int points, Sound blast) {}
    public record InheritedPlan(Explosion explosion, Presentation presentation) {}
    public record DirectPlan(double range, double speed, double padding, Sound launch, Sound impact,
                             Explosion explosion, Presentation presentation) {}
    public record CastPlan(DirectPlan direct, InheritedPlan inherited) {}

    private final Parameter range, speed, padding, radius, damage, limit;
    private final Sound launch, impact;
    private final Presentation direct, inherited;

    private BlastArrowProgram(Parameter range, Parameter speed, Parameter padding, Parameter radius, Parameter damage,
                              Parameter limit, Sound launch, Sound impact, Presentation direct, Presentation inherited) {
        this.range = range;
        this.speed = speed;
        this.padding = padding;
        this.radius = radius;
        this.damage = damage;
        this.limit = limit;
        this.launch = launch;
        this.impact = impact;
        this.direct = direct;
        this.inherited = inherited;
    }

    public static BlastArrowProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "launch", "direct", "inherited");
            number(root, "version", 1, 1);
            symbol(root, "operation", "impactAndInheritedBlast");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var p = object(root.get("parameters"), "range", "speed", "padding", "radius", "damage", "limit");
            var launch = object(root.get("launch"), "volume", "pitch");
            var direct = object(root.get("direct"), "points", "hitVolume", "hitPitch", "blastVolume", "blastPitch");
            var inherited = object(root.get("inherited"), "points", "blastVolume", "blastPitch");
            var limit = parameter(p, "limit", "maxTargets", 128);
            if (limit.fallback < 1 || limit.fallback != Math.rint(limit.fallback)) throw invalid("maxTargets");
            return new BlastArrowProgram(parameter(p, "range", "range", 128),
                    parameter(p, "speed", "projectileSpeed", 16), parameter(p, "padding", "projectileHitRadius", 4),
                    parameter(p, "radius", "radius", 32), parameter(p, "damage", "damageRatio", 100), limit,
                    sound(launch, "volume", "pitch"), sound(direct, "hitVolume", "hitPitch"),
                    presentation(direct), presentation(inherited));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("ブラストアロー宣言を読み取れません", bad);
        }
    }

    public CastPlan resolve(JsonObject params) {
        double count = limit.resolve(params);
        var explosion = new Explosion(radius.resolve(params), damage.resolve(params),
                count >= 1 && count <= Integer.MAX_VALUE && count == Math.rint(count) ? (int) count : (int) limit.fallback);
        return new CastPlan(new DirectPlan(range.resolve(params), speed.resolve(params), padding.resolve(params),
                launch, impact, explosion, direct), new InheritedPlan(explosion, inherited));
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.000001, upper));
    }

    private static Sound sound(JsonObject object, String volume, String pitch) throws IOException {
        return new Sound((float) number(object, volume, 0, 2), (float) number(object, pitch, .5, 2));
    }

    private static Presentation presentation(JsonObject object) throws IOException {
        double points = number(object, "points", 3, 48);
        if (points != Math.rint(points)) throw invalid("points");
        return new Presentation((int) points, sound(object, "blastVolume", "blastPitch"));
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
        return new IOException("ブラストアロー宣言の項目が不正です: " + field);
    }
}
