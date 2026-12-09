package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** ゲストの値を準備段階で検証し、発動時は不変のJavaレコードだけを参照する。 */
public record SmashProgram(Tuning tuning, Ground ground, Cues cues) {
    public static final String ID = "adventurer_smash";
    public record Tuning(double primaryRadius, double impactRadius, double damageRatio, double secondaryRatio,
                         double secondaryKnockback, int impactDelayTicks, int maxSecondaryTargets) {}
    public record Ground(double originHeight, double forwardRange, double backstep, double probeDepth,
                         double fallbackDepth, double contactLift) {}
    public record Cues(double swingSide, double swingHeight, double swingSpacing, double hitHeight,
                       int ringFrames, int ringPoints, float swingVolume, float swingPitch,
                       float hitVolume, float hitPitch, double knockbackLift) {}

    public Tuning resolve(JsonObject params) {
        var delay = params.get("impactDelayTicks");
        var delayTicks = delay != null && delay.isJsonPrimitive() && delay.getAsJsonPrimitive().isNumber()
                && delay.getAsDouble() == 0 ? 0 : positiveInt(params, "impactDelayTicks", tuning.impactDelayTicks());
        return new Tuning(positive(params, "primaryRadius", tuning.primaryRadius()),
                positive(params, "impactRadius", tuning.impactRadius()), positive(params, "damageRatio", tuning.damageRatio()),
                positive(params, "secondaryRatio", tuning.secondaryRatio()),
                positive(params, "secondaryKnockback", tuning.secondaryKnockback()),
                delayTicks, positiveInt(params, "maxSecondaryTargets", tuning.maxSecondaryTargets()));
    }

    private static double positive(JsonObject params, String key, double fallback) {
        var value = params.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        double n = value.getAsDouble();
        return n > 0 && Double.isFinite(n) ? n : fallback;
    }

    private static int positiveInt(JsonObject params, String key, int fallback) {
        double n = positive(params, key, fallback);
        return n >= 1 && n <= Integer.MAX_VALUE && n == Math.rint(n) ? (int) n : fallback;
    }

    public static SmashProgram parse(String source) throws IOException {
        if (source == null || source.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(source))) {
            reader.setStrictness(Strictness.STRICT);
            var root = fields(readObject(reader, 0), "version", "operation", "tuning", "ground", "cues");
            bounded(root, "version", 1, 1);
            if (!"aimedSmashWithDelayedFixedImpact".equals(root.get("operation")) || reader.peek() != JsonToken.END_DOCUMENT)
                throw invalid("操作または末尾");
            var t = fields(root.get("tuning"), "primaryRadius", "impactRadius", "damageRatio", "secondaryRatio",
                    "secondaryKnockback", "impactDelayTicks", "maxSecondaryTargets");
            var g = fields(root.get("ground"), "originHeight", "forwardRange", "backstep", "probeDepth",
                    "fallbackDepth", "contactLift");
            var a = fields(root.get("cues"), "swingSide", "swingHeight", "swingSpacing", "hitHeight",
                    "ringFrames", "ringPoints", "swingVolume", "swingPitch", "hitVolume", "hitPitch", "knockbackLift");
            return new SmashProgram(new Tuning(bounded(t, "primaryRadius", .01, 64), bounded(t, "impactRadius", .01, 32),
                    bounded(t, "damageRatio", .01, 100), bounded(t, "secondaryRatio", .01, 100),
                    bounded(t, "secondaryKnockback", .01, 8), integer(t, "impactDelayTicks", 0, 1200),
                    integer(t, "maxSecondaryTargets", 1, 64)),
                    new Ground(bounded(g, "originHeight", 0, 4), bounded(g, "forwardRange", .01, 12),
                            bounded(g, "backstep", .1, 3), bounded(g, "probeDepth", .01, 8),
                            bounded(g, "fallbackDepth", .01, 16), bounded(g, "contactLift", 0, .5)),
                    new Cues(bounded(a, "swingSide", 0, 5), bounded(a, "swingHeight", 0, 8),
                            bounded(a, "swingSpacing", .1, 3), bounded(a, "hitHeight", 0, 3),
                            integer(a, "ringFrames", 1, 16), integer(a, "ringPoints", 3, 64),
                            (float) bounded(a, "swingVolume", 0, 2), (float) bounded(a, "swingPitch", .5, 2),
                            (float) bounded(a, "hitVolume", 0, 2), (float) bounded(a, "hitPitch", .5, 2),
                            bounded(a, "knockbackLift", 0, 1)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("スマッシュ宣言を読み取れません", bad);
        }
    }

    private static Map<String, Object> readObject(JsonReader reader, int depth) throws IOException {
        if (depth > 1 || reader.peek() != JsonToken.BEGIN_OBJECT) throw invalid("階層");
        var fields = new LinkedHashMap<String, Object>();
        reader.beginObject();
        while (reader.hasNext()) {
            var key = reader.nextName();
            if (fields.containsKey(key) || fields.size() >= 12) throw invalid(key);
            fields.put(key, switch (reader.peek()) {
                case BEGIN_OBJECT -> readObject(reader, depth + 1);
                case NUMBER -> new BigDecimal(reader.nextString());
                case STRING -> reader.nextString();
                default -> throw invalid(key);
            });
        }
        reader.endObject();
        return fields;
    }

    private static Map<?, ?> fields(Object value, String... expected) throws IOException {
        if (!(value instanceof Map<?, ?> fields) || !fields.keySet().equals(Set.of(expected)))
            throw invalid("項目名");
        return fields;
    }

    private static double bounded(Map<?, ?> fields, String key, double min, double max) throws IOException {
        if (!(fields.get(key) instanceof BigDecimal n) || n.compareTo(BigDecimal.valueOf(min)) < 0
                || n.compareTo(BigDecimal.valueOf(max)) > 0) throw invalid(key);
        return n.doubleValue();
    }

    private static int integer(Map<?, ?> fields, String key, int min, int max) throws IOException {
        double n = bounded(fields, key, min, max);
        if (n != Math.rint(n)) throw invalid(key);
        return (int) n;
    }

    private static IOException invalid(String key) {
        return new IOException("スマッシュ宣言の項目が不正です: " + key);
    }
}
