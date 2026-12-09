package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 更新時に宣言を検証し、発動時は不変の型付き計画だけを参照する。 */
public record TrinityEdgeProgram(Tuning tuning, List<Element> damage, List<Condition> conditions,
                                 List<Slash> slashes, Ring ring, Sound sound) {
    public static final String ID = "swordmaster_trinity_edge";
    public enum Element { FIRE, ICE, LIGHTNING }
    public enum Condition { BURNING, CHILLED, SHOCKED }
    public enum Particle { FLAME, SNOWFLAKE, ELECTRIC_SPARK }
    public record Tuning(double range, double angle, int maxTargets, double damageRatio, double conditionBonusRatio) {}
    public record Slash(double y, double scale, Particle particle, boolean rising) {}
    public record Ring(double radius, int points) {}
    public record Sound(float volume, float pitch) {}

    public TrinityEdgeProgram {
        damage = List.copyOf(damage);
        conditions = List.copyOf(conditions);
        slashes = List.copyOf(slashes);
        if (damage.size() != 3 || Set.copyOf(damage).size() != 3
                || conditions.size() != 3 || Set.copyOf(conditions).size() != 3 || slashes.size() != 3)
            throw new IllegalArgumentException("三煌終刃は三つの異なる属性と状態を必要とします");
    }

    public Tuning resolve(JsonObject params) {
        return new Tuning(positive(params, "range", tuning.range()), positive(params, "angle", tuning.angle()),
                positiveInt(params, "maxTargets", tuning.maxTargets()), positive(params, "damageRatio", tuning.damageRatio()),
                positive(params, "conditionBonusRatio", tuning.conditionBonusRatio()));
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

    public static TrinityEdgeProgram parse(String source) throws IOException {
        if (source == null || source.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(source))) {
            reader.setStrictness(Strictness.STRICT);
            var root = fields(readObject(reader, 0), "version", "operation", "tuning", "damage",
                    "conditions", "slashes", "ring", "sound");
            bounded(root, "version", 1, 1);
            if (!"instantCompoundMeleeCone".equals(root.get("operation")) || reader.peek() != JsonToken.END_DOCUMENT)
                throw invalid("操作または末尾");
            var tuning = fields(root.get("tuning"), "range", "angle", "maxTargets", "damageRatio", "conditionBonusRatio");
            var values = new Tuning(bounded(tuning, "range", .01, 128), bounded(tuning, "angle", .01, 360),
                    integer(tuning, "maxTargets", 1, 64), bounded(tuning, "damageRatio", .01, 100),
                    bounded(tuning, "conditionBonusRatio", .0001, 10));
            var damage = fields(root.get("damage"), "first", "second", "third");
            var conditions = fields(root.get("conditions"), "first", "second", "third");
            var slashes = fields(root.get("slashes"), "lower", "middle", "upper");
            var ring = fields(root.get("ring"), "radius", "points");
            var sound = fields(root.get("sound"), "volume", "pitch");
            return new TrinityEdgeProgram(values, List.of(
                    named(Element.class, damage, "first"), named(Element.class, damage, "second"),
                    named(Element.class, damage, "third")), List.of(
                    named(Condition.class, conditions, "first"), named(Condition.class, conditions, "second"),
                    named(Condition.class, conditions, "third")),
                    List.of(slash(slashes.get("lower")), slash(slashes.get("middle")), slash(slashes.get("upper"))),
                    new Ring(bounded(ring, "radius", .01, 8), integer(ring, "points", 1, 64)),
                    new Sound((float) bounded(sound, "volume", 0, 2), (float) bounded(sound, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("三煌終刃の宣言を読み取れません", bad);
        }
    }

    private static Slash slash(Object source) throws IOException {
        var values = fields(source, "y", "scale", "particle", "rising");
        if (!(values.get("rising") instanceof Boolean rising)) throw invalid("rising");
        return new Slash(bounded(values, "y", -4, 4), bounded(values, "scale", .01, 2),
                named(Particle.class, values, "particle"), rising);
    }

    private static <E extends Enum<E>> E named(Class<E> type, Map<?, ?> fields, String key) throws IOException {
        if (!(fields.get(key) instanceof String name)) throw invalid(key);
        return Enum.valueOf(type, name);
    }

    private static Map<String, Object> readObject(JsonReader reader, int depth) throws IOException {
        if (depth > 2 || reader.peek() != JsonToken.BEGIN_OBJECT) throw invalid("階層");
        var fields = new LinkedHashMap<String, Object>();
        reader.beginObject();
        while (reader.hasNext()) {
            var key = reader.nextName();
            if (fields.containsKey(key) || fields.size() >= 12) throw invalid(key);
            fields.put(key, switch (reader.peek()) {
                case BEGIN_OBJECT -> readObject(reader, depth + 1);
                case NUMBER -> new BigDecimal(reader.nextString());
                case STRING -> reader.nextString();
                case BOOLEAN -> reader.nextBoolean();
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
        return new IOException("三煌終刃宣言の項目が不正です: " + key);
    }
}
