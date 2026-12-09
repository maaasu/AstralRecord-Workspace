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
public record StormChainProgram(Tuning tuning, Cues cues) {
    public static final String ID = "wizard_storm_chain";
    public record Tuning(double range, double hitRadius, double chainRadius, double damageRatio,
                         double conditionChance, int conditionTicks, int maxTargets) {}
    public record Cues(int delayTicks, double missSpacing, double hopSpacing, double ringRadius,
                       int ringPoints, float hitVolume, float hitPitch) {}

    public Tuning resolve(JsonObject params) {
        var chance = params.get("conditionChance");
        double chanceValue = chance != null && chance.isJsonPrimitive() && chance.getAsJsonPrimitive().isNumber()
                ? chance.getAsDouble() : tuning.conditionChance();
        if (!Double.isFinite(chanceValue) || chanceValue < 0) chanceValue = tuning.conditionChance();
        return new Tuning(positive(params, "range", tuning.range()), positive(params, "hitRadius", tuning.hitRadius()),
                positive(params, "chainRadius", tuning.chainRadius()), positive(params, "damageRatio", tuning.damageRatio()),
                chanceValue, positiveInt(params, "conditionTicks", tuning.conditionTicks()),
                positiveInt(params, "maxTargets", tuning.maxTargets()));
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

    public static StormChainProgram parse(String source) throws IOException {
        if (source == null || source.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(source))) {
            reader.setStrictness(Strictness.STRICT);
            var root = fields(readObject(reader, 0), "version", "operation", "tuning", "cues");
            bounded(root, "version", 1, 1);
            if (!"aimedSequentialStormChain".equals(root.get("operation")) || reader.peek() != JsonToken.END_DOCUMENT)
                throw invalid("操作または末尾");
            var t = fields(root.get("tuning"), "range", "hitRadius", "chainRadius", "damageRatio",
                    "conditionChance", "conditionTicks", "maxTargets");
            var a = fields(root.get("cues"), "delayTicks", "missSpacing", "hopSpacing", "ringRadius",
                    "ringPoints", "hitVolume", "hitPitch");
            return new StormChainProgram(new Tuning(bounded(t, "range", .01, 128), bounded(t, "hitRadius", .01, 4),
                    bounded(t, "chainRadius", .01, 32), bounded(t, "damageRatio", .01, 100),
                    bounded(t, "conditionChance", 0, 100), integer(t, "conditionTicks", 1, 12000),
                    integer(t, "maxTargets", 1, 64)),
                    new Cues(integer(a, "delayTicks", 1, 10), bounded(a, "missSpacing", .1, 2),
                            bounded(a, "hopSpacing", .1, 2), bounded(a, "ringRadius", .01, 4),
                            integer(a, "ringPoints", 3, 64), (float) bounded(a, "hitVolume", 0, 2),
                            (float) bounded(a, "hitPitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("ストームチェイン宣言を読み取れません", bad);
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
        return new IOException("ストームチェイン宣言の項目が不正です: " + key);
    }
}
