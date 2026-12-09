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

/** 連撃の間隔と分岐を候補世代で検証し、発動ごとの不変な計画を返す。 */
public final class CrescentDuetProgram {
    public static final String ID = "swordmaster_crescent_duet";
    public static final String HOOK = "compileCrescentDuet";
    public enum Particle { PORTAL, CRIT }
    public record Cue(Particle particle, double rise, float pitch) {}
    public record Shape(int bands, int segments, double halfAngle, double bandHeight, float volume) {}
    public record Plan(double range, double angle, int limit, double damage, int firstDelay, int interval,
                       double multiplier, Cue opening, Cue normal, Cue empowered, Shape shape) {}

    private final int firstDelay;
    private final Cue opening;
    private final Cue normal;
    private final Cue empowered;
    private final Shape shape;

    private CrescentDuetProgram(int firstDelay, Cue opening, Cue normal, Cue empowered, Shape shape) {
        this.firstDelay = firstDelay;
        this.opening = opening;
        this.normal = normal;
        this.empowered = empowered;
        this.shape = shape;
    }

    public static CrescentDuetProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "hit", "first", "follow", "shape");
            number(root, "version", 1, 1);
            symbol(root, "operation", "twoLiveAimSlashes");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var hit = object(root.get("hit"), "range", "angle", "limit", "damage");
            symbol(hit, "range", "range");
            symbol(hit, "angle", "angle");
            symbol(hit, "limit", "maxTargets");
            symbol(hit, "damage", "damageRatio");
            var first = object(root.get("first"), "delayTicks", "particle", "rise", "pitch");
            var follow = object(root.get("follow"), "interval", "multiplier", "condition", "normal", "empowered");
            symbol(follow, "interval", "intervalTicks");
            symbol(follow, "multiplier", "criticalMultiplier");
            symbol(follow, "condition", "anyFirstStrikeCritical");
            var shape = object(root.get("shape"), "bands", "segments", "halfAngle", "bandHeight", "volume");
            return new CrescentDuetProgram(integer(first, "delayTicks", 1, 40), cue(first),
                    cue(object(follow.get("normal"), "particle", "rise", "pitch")),
                    cue(object(follow.get("empowered"), "particle", "rise", "pitch")),
                    new Shape(integer(shape, "bands", 1, 4), integer(shape, "segments", 1, 64),
                            number(shape, "halfAngle", .01, 180), number(shape, "bandHeight", 0, 2),
                            (float) number(shape, "volume", 0, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("月影双斬宣言を読み取れません", bad);
        }
    }

    private static Cue cue(JsonObject source) throws IOException {
        if (!(source.get("particle") instanceof JsonPrimitive raw) || !raw.isString()) throw invalid("particle");
        return new Cue(Particle.valueOf(raw.getAsString()), number(source, "rise", 0, 3),
                (float) number(source, "pitch", .5, 2));
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "range", 4.5), positive(params, "angle", 65), positiveInt(params, "maxTargets", 5),
                positive(params, "damageRatio", 2), firstDelay, positiveInt(params, "intervalTicks", 4),
                positive(params, "criticalMultiplier", 1.6), opening, normal, empowered, shape);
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
        return new IOException("月影双斬宣言の項目が不正です: " + field);
    }
}
