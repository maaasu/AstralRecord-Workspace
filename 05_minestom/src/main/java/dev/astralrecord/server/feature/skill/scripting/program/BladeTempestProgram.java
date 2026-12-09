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

/** マスターの多段攻撃と、回転・会心演出の検証済み計画。 */
public final class BladeTempestProgram {
    public static final String ID = "swordmaster_blade_tempest";
    public static final String HOOK = "compileBladeTempest";
    public enum RiseOn { EVEN, ODD }
    public record Motion(double centerHeight, int quarterTurns, RiseOn riseOn) {
        public boolean rising(int frame) { return (frame % 2 == 0) == (riseOn == RiseOn.EVEN); }
    }
    public record Cues(int sweepPoints, double criticalRadius, int criticalPoints) {}
    public record Slash(int bands, int segments, double halfAngle, double bandHeight,
                        double rise, float volume, float risingPitch, float flatPitch) {}
    public record Plan(double radius, int limit, double damage, int count, int interval, Motion motion, Cues cues, Slash slash) {}

    private final Motion motion;
    private final Cues cues;
    private final Slash slash;

    private BladeTempestProgram(Motion motion, Cues cues, Slash slash) {
        this.motion = motion;
        this.cues = cues;
        this.slash = slash;
    }

    public static BladeTempestProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "hit", "cadence", "motion", "cues", "slash");
            number(root, "version", 1, 1);
            symbol(root, "operation", "followingRotatingMeleePulses");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var hit = object(root.get("hit"), "radius", "limit", "damage");
            symbol(hit, "radius", "radius");
            symbol(hit, "limit", "maxTargets");
            symbol(hit, "damage", "damageRatio");
            var cadence = object(root.get("cadence"), "count", "interval");
            symbol(cadence, "count", "hitCount");
            symbol(cadence, "interval", "intervalTicks");
            var motion = object(root.get("motion"), "centerHeight", "quarterTurns", "riseOn");
            var rise = motion.get("riseOn");
            if (!(rise instanceof JsonPrimitive kind) || !kind.isString()) throw invalid("riseOn");
            var riseOn = switch (kind.getAsString()) {
                case "even" -> RiseOn.EVEN;
                case "odd" -> RiseOn.ODD;
                default -> throw invalid("riseOn");
            };
            var cues = object(root.get("cues"), "sweepPoints", "criticalRadius", "criticalPoints");
            var slash = object(root.get("slash"), "bands", "segments", "halfAngle", "bandHeight",
                    "rise", "volume", "risingPitch", "flatPitch");
            return new BladeTempestProgram(new Motion(number(motion, "centerHeight", 0, 3),
                    integer(motion, "quarterTurns", -4, 4), riseOn),
                    new Cues(integer(cues, "sweepPoints", 3, 64), number(cues, "criticalRadius", .01, 8),
                            integer(cues, "criticalPoints", 3, 64)),
                    new Slash(integer(slash, "bands", 1, 4), integer(slash, "segments", 1, 64),
                            number(slash, "halfAngle", .01, 180), number(slash, "bandHeight", 0, 2),
                            number(slash, "rise", 0, 3), (float) number(slash, "volume", 0, 2),
                            (float) number(slash, "risingPitch", .5, 2), (float) number(slash, "flatPitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("旋風剣舞宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "radius", 4), positiveInt(params, "maxTargets", 6), positive(params, "damageRatio", 1.5),
                positiveInt(params, "hitCount", 4), positiveInt(params, "intervalTicks", 4), motion, cues, slash);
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
        return new IOException("旋風剣舞宣言の項目が不正です: " + field);
    }
}
