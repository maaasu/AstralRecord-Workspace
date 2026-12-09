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

/** フロストボールの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class FrostBallProgram {
    private record Parameter(String key, double fallback) {
        private double resolve(JsonObject resolved) { return resolve(resolved, false); }

        private double resolve(JsonObject resolved, boolean allowZero) {
            if (resolved.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double number = raw.getAsDouble();
                if (Double.isFinite(number) && (allowZero ? number >= 0d : number > 0d)) return number;
            }
            return fallback;
        }
        private int integer(JsonObject resolved) {
            double number = resolve(resolved);
            return number <= Integer.MAX_VALUE && number == Math.rint(number) ? (int) number : (int) fallback;
        }
    }
    public record Resolved(double range, double radius, double ratio, int maxTargets, double speed, double padding,
                           double chance, int duration) {}
    public record Sound(float volume, float pitch) {}

    private final Parameter range, radius, ratio, maxTargets, speed, padding, chance, duration;
    private final Sound launch, impact;
    private final int ringPoints;

    private FrostBallProgram(Parameter range, Parameter radius, Parameter ratio, Parameter maxTargets,
                            Parameter speed, Parameter padding, Parameter chance, Parameter duration,
                             Sound launch, Sound impact, int ringPoints) {
        this.range = range;
        this.radius = radius;
        this.ratio = ratio;
        this.maxTargets = maxTargets;
        this.speed = speed;
        this.padding = padding;
        this.launch = launch;
        this.chance = chance;
        this.duration = duration;
        this.impact = impact;
        this.ringPoints = ringPoints;
    }

    public static FrostBallProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("フロストボール宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "projectile", "launch", "impact");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1)
                throw new IOException("フロストボール宣言の版が不正です");
            symbol(root, "operation", "iceProjectileWithContactFreezeSplash");
            var params = object(root.get("parameters"), "range", "radius", "ratio", "maxTargets", "speed", "padding", "chance", "duration");
            var projectile = object(root.get("projectile"), "trail", "contact", "prism");
            symbol(projectile, "trail", "snowflake");
            symbol(projectile, "contact", "snowflake");
            symbol(projectile, "prism", "ice");
            var launch = object(root.get("launch"), "sound", "volume", "pitch");
            var impact = object(root.get("impact"), "targetCenter", "blockCenter", "rangeExhausted", "condition", "order",
                    "points", "sound", "volume", "pitch");
            symbol(impact, "targetCenter", "contact");
            symbol(impact, "blockCenter", "lastVisiblePoint");
            symbol(impact, "rangeExhausted", "none");
            symbol(impact, "condition", "frozenAfterReportedDamage");
            symbol(impact, "order", "snowPointThenRingThenSoundThenNearestIceDamage");
            double points = number(impact, "points", 3, 64);
            var limit = parameter(params, "maxTargets", "maxTargets", 64);
            var duration = parameter(params, "duration", "freezeDurationTicks", 1200);
            if (points != Math.rint(points) || !integralFallback(limit) || !integralFallback(duration))
                throw new IOException("フロストボール宣言の個数は整数が必要です");
            return new FrostBallProgram(parameter(params, "range", "range", 128),
                    parameter(params, "radius", "radius", 32), parameter(params, "ratio", "damageRatio", 100), limit,
                    parameter(params, "speed", "projectileSpeed", 16),
                    parameter(params, "padding", "projectileHitRadius", 4),
                    parameter(params, "chance", "freezeChance", 0, 100), duration,
                    sound(launch, "block.glass.break"), sound(impact, "block.glass.break"), (int) points);
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("フロストボール宣言を読み取れません", malformed);
        }
    }

    private static boolean integralFallback(Parameter parameter) {
        return parameter.fallback >= 1 && parameter.fallback == Math.rint(parameter.fallback);
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        return parameter(parent, field, key, 0.01, upper);
    }

    private static Parameter parameter(JsonObject parent, String field, String key, double lower, double upper)
            throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", lower, upper));
    }

    private static Sound sound(JsonObject object, String id) throws IOException {
        symbol(object, "sound", id);
        return new Sound((float) number(object, "volume", 0, 2), (float) number(object, "pitch", 0.5, 2));
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("フロストボール宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("フロストボール宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("フロストボール宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("フロストボール宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("フロストボール宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("フロストボール宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("フロストボール宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        return new Resolved(range.resolve(resolved), radius.resolve(resolved), ratio.resolve(resolved),
                maxTargets.integer(resolved), speed.resolve(resolved), padding.resolve(resolved),
                chance.resolve(resolved, true), duration.integer(resolved));
    }

    public Sound launch() { return launch; }
    public Sound impact() { return impact; }
    public int ringPoints() { return ringPoints; }
}
