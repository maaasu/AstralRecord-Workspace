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
public record AstralEdgeProgram(Tuning tuning, Sweep sweep, Thrust thrust) {
    public static final String ID = "adventurer_astral_edge";
    public record Tuning(double reach, int maxTargets, double sweepDamage, double thrustDamage, double energyRecoveryRatio) {}
    public record Sweep(int frames, double halfAngle, double innerRadius, double middleRadius, double outerRadius,
                        double referenceReach, int points, float startVolume, float startPitch) {}
    public record Thrust(int delayTicks, double spacing, float contactVolume, float contactPitch) {}

    public Tuning resolve(JsonObject params) {
        return new Tuning(positive(params, "reach", tuning.reach()), positiveInt(params, "maxTargets", tuning.maxTargets()),
                ratioAt(params, 0, tuning.sweepDamage()), ratioAt(params, 1, tuning.thrustDamage()),
                Math.min(1, positive(params, "energyRecoveryRatio", tuning.energyRecoveryRatio())));
    }

    private static double ratioAt(JsonObject params, int index, double fallback) {
        if (!(params.get("damageRatios") instanceof com.google.gson.JsonArray ratios) || ratios.size() <= index)
            return fallback;
        var raw = ratios.get(index);
        double n = raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isNumber() ? raw.getAsDouble() : fallback;
        return n > 0 && Double.isFinite(n) ? n : fallback;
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

    public static AstralEdgeProgram parse(String source) throws IOException {
        if (source == null || source.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(source))) {
            reader.setStrictness(Strictness.STRICT);
            var root = fields(readObject(reader, 0), "version", "operation", "tuning", "sweep", "thrust");
            bounded(root, "version", 1, 1);
            if (!"sweepWithDelayedLiveThrust".equals(root.get("operation")) || reader.peek() != JsonToken.END_DOCUMENT)
                throw invalid("操作または末尾");
            var t = fields(root.get("tuning"), "reach", "maxTargets", "sweepDamage", "thrustDamage", "energyRecoveryRatio");
            var s = fields(root.get("sweep"), "frames", "halfAngle", "innerRadius", "middleRadius", "outerRadius",
                    "referenceReach", "points", "startVolume", "startPitch");
            var h = fields(root.get("thrust"), "delayTicks", "spacing", "contactVolume", "contactPitch");
            double inner = bounded(s, "innerRadius", .01, 32);
            double middle = bounded(s, "middleRadius", inner, 32);
            double outer = bounded(s, "outerRadius", middle, 32);
            return new AstralEdgeProgram(new Tuning(bounded(t, "reach", .01, 32), integer(t, "maxTargets", 1, 64),
                    bounded(t, "sweepDamage", .01, 100), bounded(t, "thrustDamage", .01, 100),
                    bounded(t, "energyRecoveryRatio", .0001, 1)),
                    new Sweep(integer(s, "frames", 1, 16), bounded(s, "halfAngle", .01, 180),
                            inner, middle, outer, bounded(s, "referenceReach", .1, 32), integer(s, "points", 2, 64),
                            (float) bounded(s, "startVolume", 0, 2), (float) bounded(s, "startPitch", .5, 2)),
                    new Thrust(integer(h, "delayTicks", 1, 60), bounded(h, "spacing", .1, 3),
                            (float) bounded(h, "contactVolume", 0, 2), (float) bounded(h, "contactPitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("アストラルエッジ宣言を読み取れません", bad);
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
        return new IOException("アストラルエッジ宣言の項目が不正です: " + key);
    }
}
