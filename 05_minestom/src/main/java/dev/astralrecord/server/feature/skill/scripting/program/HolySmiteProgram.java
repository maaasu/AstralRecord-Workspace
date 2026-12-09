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
public record HolySmiteProgram(Pillar pillar, Weakness weakness, Cues cues) {
    public static final String ID = "paladin_holy_smite";
    public record Pillar(int durationTicks, int impactIntervalTicks, int maxTargets, double radius,
                         double pillarHeight, double damageRatio, double slashRingRadius) {}
    public record Weakness(double chance, int duration, double strength) {}
    public record Cues(int idleInterval, double idleSpacing, double idleRingHeight, double idleRingRadius,
                       int idleRingPoints, double hitSpacing, int slashRingPoints) {}

    /** 共有柱へ渡す、発動時マスタで解決済みの不変値。 */
    public record Plan(Pillar pillar, Weakness weakness, Cues cues) {}

    public Plan resolve(JsonObject params) {
        var chance = params.get("weaknessChance");
        double chanceValue = chance != null && chance.isJsonPrimitive() && chance.getAsJsonPrimitive().isNumber()
                ? chance.getAsDouble() : weakness.chance();
        if (!Double.isFinite(chanceValue) || chanceValue < 0) chanceValue = weakness.chance();
        return new Plan(new Pillar(positiveInt(params, "durationTicks", pillar.durationTicks()),
                positiveInt(params, "impactIntervalTicks", pillar.impactIntervalTicks()),
                positiveInt(params, "maxTargets", pillar.maxTargets()), positive(params, "radius", pillar.radius()),
                positive(params, "pillarHeight", pillar.pillarHeight()), positive(params, "damageRatio", pillar.damageRatio()),
                positive(params, "slashRingRadius", pillar.slashRingRadius())),
                new Weakness(chanceValue, positiveInt(params, "weaknessDurationTicks", weakness.duration()),
                        positive(params, "weaknessStrength", weakness.strength())), cues);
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

    public static HolySmiteProgram parse(String source) throws IOException {
        if (source == null || source.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(source))) {
            reader.setStrictness(Strictness.STRICT);
            var root = fields(readObject(reader, 0), "version", "operation", "pillar", "weakness", "cues");
            bounded(root, "version", 1, 1);
            if (!"holySmitePillar".equals(root.get("operation")) || reader.peek() != JsonToken.END_DOCUMENT)
                throw invalid("操作または末尾");
            var p = fields(root.get("pillar"), "durationTicks", "impactIntervalTicks", "maxTargets", "radius",
                    "pillarHeight", "damageRatio", "slashRingRadius");
            var w = fields(root.get("weakness"), "weaknessChance", "weaknessDurationTicks", "weaknessStrength");
            var a = fields(root.get("cues"), "idleInterval", "idleSpacing", "idleRingHeight", "idleRingRadius",
                    "idleRingPoints", "hitSpacing", "slashRingPoints");
            return new HolySmiteProgram(
                    new Pillar(integer(p, "durationTicks", 1, 12000), integer(p, "impactIntervalTicks", 1, 12000),
                            integer(p, "maxTargets", 1, 64), bounded(p, "radius", .01, 32),
                            bounded(p, "pillarHeight", .01, 32), bounded(p, "damageRatio", .01, 100),
                            bounded(p, "slashRingRadius", .01, 8)),
                    new Weakness(bounded(w, "weaknessChance", 0, 100),
                            integer(w, "weaknessDurationTicks", 1, 12000), bounded(w, "weaknessStrength", .01, 100)),
                    new Cues(integer(a, "idleInterval", 1, 20), bounded(a, "idleSpacing", .1, 3),
                            bounded(a, "idleRingHeight", 0, 2), bounded(a, "idleRingRadius", .01, 8),
                            integer(a, "idleRingPoints", 3, 64), bounded(a, "hitSpacing", .1, 3),
                            integer(a, "slashRingPoints", 3, 64)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("聖撃宣言を読み取れません", bad);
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
        return new IOException("聖撃宣言の項目が不正です: " + key);
    }
}
