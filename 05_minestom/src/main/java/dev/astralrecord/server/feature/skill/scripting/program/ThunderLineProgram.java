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
public record ThunderLineProgram(Tuning tuning, Cues cues) {
    public static final String ID = "swordmaster_thunder_line";
    public record Tuning(double range, double hitRadius, int maxTargets, double damageRatio,
                         double conditionChance, int conditionTicks) {}
    public record Cues(double spacing, float impactVolume, float impactPitch) {}

    public Tuning resolve(JsonObject params) {
        return new Tuning(positive(params, "range", tuning.range()), positive(params, "hitRadius", tuning.hitRadius()),
                positiveInt(params, "maxTargets", tuning.maxTargets()), positive(params, "damageRatio", tuning.damageRatio()),
                positive(params, "conditionChance", tuning.conditionChance()),
                positiveInt(params, "conditionTicks", tuning.conditionTicks()));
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

    public static ThunderLineProgram parse(String source) throws IOException {
        if (source == null || source.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(source))) {
            reader.setStrictness(Strictness.STRICT);
            var root = fields(readObject(reader, 0), "version", "operation", "tuning", "cues");
            bounded(root, "version", 1, 1);
            if (!"instantClippedThunderLine".equals(root.get("operation")) || reader.peek() != JsonToken.END_DOCUMENT)
                throw invalid("操作または末尾");
            var t = fields(root.get("tuning"), "range", "hitRadius", "maxTargets", "damageRatio", "conditionChance",
                    "conditionTicks");
            var a = fields(root.get("cues"), "spacing", "impactVolume", "impactPitch");
            return new ThunderLineProgram(new Tuning(bounded(t, "range", .01, 128), bounded(t, "hitRadius", .01, 4),
                    integer(t, "maxTargets", 1, 64), bounded(t, "damageRatio", .01, 100),
                    bounded(t, "conditionChance", .0001, 100), integer(t, "conditionTicks", 1, 12000)),
                    new Cues(bounded(a, "spacing", .1, 2), (float) bounded(a, "impactVolume", 0, 2),
                            (float) bounded(a, "impactPitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("サンダーライン宣言を読み取れません", bad);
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
        return new IOException("サンダーライン宣言の項目が不正です: " + key);
    }
}
