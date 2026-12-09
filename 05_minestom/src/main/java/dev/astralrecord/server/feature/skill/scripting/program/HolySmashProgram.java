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

/** 検証済みのホーリースマッシュ。エンジンやプレイヤー、マスター参照を持たない。 */
public final class HolySmashProgram {
    private record Value(String key, double fallback) {
        public double resolve(JsonObject params) {
            if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double n = raw.getAsDouble();
                if (Double.isFinite(n) && n > 0d) return n;
            }
            return fallback;
        }

        public int resolveInteger(JsonObject params) {
            double n = resolve(params);
            return n >= 1 && n <= Integer.MAX_VALUE && n == Math.rint(n) ? (int) n : (int) fallback;
        }
    }

    public record Resolved(double range, double angle, int limit, double hitRatio, double defense,
                           int defenseTicks, double energy, int cooldown) {}
    public record Slash(double height, double rangeScale, double angleScale, int points) {}
    public record DefenseRing(double radius, int points) {}

    private final Value range, angle, limit, hitRatio, defense, defenseTicks, energy, cooldown;
    private final Slash slash;
    private final DefenseRing defenseRing;

    private HolySmashProgram(Value range, Value angle, Value limit, Value hitRatio, Value defense,
                             Value defenseTicks, Value energy, Value cooldown, Slash slash, DefenseRing defenseRing) {
        this.range = range;
        this.angle = angle;
        this.limit = limit;
        this.hitRatio = hitRatio;
        this.defense = defense;
        this.defenseTicks = defenseTicks;
        this.energy = energy;
        this.cooldown = cooldown;
        this.slash = slash;
        this.defenseRing = defenseRing;
    }

    public static HolySmashProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("ホーリースマッシュ宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "target", "hit", "fieldBonus",
                    "parameters", "slash", "defenseRing");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("宣言の末尾が不正です");
            numeric(root, "version", 1, 1);
            symbol(root, "operation", "meleeConeWithOwnFieldBonus");
            symbol(root, "target", "nearestVisibleHostiles");
            symbol(root, "hit", "meleeNoneWithDivineChaserOnDamage");
            symbol(root, "fieldBonus", "ownFieldNonEvadedEachRecoverOnceAndOverrideCooldown");
            var params = object(root.get("parameters"), "range", "angle", "limit", "hitRatio", "defense",
                    "defenseTicks", "energy", "cooldown");
            var slash = object(root.get("slash"), "height", "rangeScale", "angleScale", "points", "particle");
            var ring = object(root.get("defenseRing"), "radius", "points", "particle");
            symbol(slash, "particle", "endRod");
            symbol(ring, "particle", "smoke");
            return new HolySmashProgram(value(params, "range", "range", 64, false),
                    value(params, "angle", "targetAngle", 180, false), value(params, "limit", "maxTargets", 64, true),
                    value(params, "hitRatio", "damageRatio", 10, false),
                    value(params, "defense", "defenseReductionRatio", 100, false),
                    value(params, "defenseTicks", "defenseDebuffDurationTicks", 1200, true),
                    value(params, "energy", "energyRecoveryAmount", 1000, false),
                    value(params, "cooldown", "reducedCooldownTicks", 7200, true),
                    new Slash(numeric(slash, "height", -2, 2), numeric(slash, "rangeScale", .01, 1),
                            numeric(slash, "angleScale", .01, .5), integer(slash, "points", 3, 64)),
                    new DefenseRing(numeric(ring, "radius", .01, 4), integer(ring, "points", 3, 64)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("ホーリースマッシュ宣言を読み取れません", malformed);
        }
    }

    private static Value value(JsonObject parent, String field, String key, double max, boolean integral) throws IOException {
        var shape = object(parent.get(field), "key", "fallback");
        symbol(shape, "key", key);
        return new Value(key, integral ? integer(shape, "fallback", 1, max) : numeric(shape, "fallback", 0.0001, max));
    }

    private static int integer(JsonObject object, String key, double low, double high) throws IOException {
        var decimal = decimal(object, key, low, high);
        try {
            return decimal.intValueExact();
        } catch (ArithmeticException malformed) {
            throw new IOException("宣言の個数と時間は整数である必要があります: " + key, malformed);
        }
    }

    private static double numeric(JsonObject object, String key, double low, double high) throws IOException {
        return decimal(object, key, low, high).doubleValue();
    }

    private static BigDecimal decimal(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("宣言の数値型が不正です: " + key);
        var n = raw.getAsBigDecimal();
        if (n.compareTo(BigDecimal.valueOf(low)) < 0 || n.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("宣言の数値が範囲外です: " + key);
        return n;
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !value.equals(raw.getAsString()))
            throw new IOException("宣言の識別子が不正です: " + key);
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var result = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (result.has(key)) throw new IOException("宣言に同じ項目があります");
                    result.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield result;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject params) {
        return new Resolved(range.resolve(params), angle.resolve(params), limit.resolveInteger(params), hitRatio.resolve(params),
                defense.resolve(params), defenseTicks.resolveInteger(params), energy.resolve(params), cooldown.resolveInteger(params));
    }

    public Slash slash() { return slash; }
    public DefenseRing defenseRing() { return defenseRing; }
}
