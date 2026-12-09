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

/** ファイアボールの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class FireballProgram {
    private record Parameter(String key, double fallback) {
        private double resolve(JsonObject resolved) {
            if (resolved.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double number = raw.getAsDouble();
                if (Double.isFinite(number) && number > 0d) return number;
            }
            return fallback;
        }
        private int integer(JsonObject resolved) {
            double number = resolve(resolved);
            return number <= Integer.MAX_VALUE && number == Math.rint(number) ? (int) number : (int) fallback;
        }
    }
    public record Resolved(double range, double radius, double ratio, int maxTargets, double speed, double padding) {}
    public record Sound(float volume, float pitch) {}

    private final Parameter range, radius, ratio, maxTargets, speed, padding;
    private final Sound launch, explosion;
    private final int ringPoints;

    private FireballProgram(Parameter range, Parameter radius, Parameter ratio, Parameter maxTargets,
                            Parameter speed, Parameter padding, Sound launch, Sound explosion, int ringPoints) {
        this.range = range;
        this.radius = radius;
        this.ratio = ratio;
        this.maxTargets = maxTargets;
        this.speed = speed;
        this.padding = padding;
        this.launch = launch;
        this.explosion = explosion;
        this.ringPoints = ringPoints;
    }

    public static FireballProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("ファイアボール宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "projectile", "launch", "impact");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1)
                throw new IOException("ファイアボール宣言の版が不正です");
            symbol(root, "operation", "fireProjectileWithContactSplash");
            var params = object(root.get("parameters"), "range", "radius", "ratio", "maxTargets", "speed", "padding");
            var projectile = object(root.get("projectile"), "trail", "contact");
            symbol(projectile, "trail", "flame");
            symbol(projectile, "contact", "flame");
            var launch = object(root.get("launch"), "sound", "volume", "pitch");
            var impact = object(root.get("impact"), "targetCenter", "blockCenter", "rangeExhausted", "order",
                    "points", "sound", "volume", "pitch");
            symbol(impact, "targetCenter", "contact");
            symbol(impact, "blockCenter", "lastVisiblePoint");
            symbol(impact, "rangeExhausted", "none");
            symbol(impact, "order", "explosionThenRingThenNearestFireDamageThenSound");
            double points = number(impact, "points", 3, 64);
            var limit = parameter(params, "maxTargets", "maxTargets", 64);
            if (points != Math.rint(points) || limit.fallback < 1 || limit.fallback != Math.rint(limit.fallback))
                throw new IOException("ファイアボール宣言の個数は整数が必要です");
            return new FireballProgram(parameter(params, "range", "range", 128),
                    parameter(params, "radius", "radius", 32), parameter(params, "ratio", "damageRatio", 100), limit,
                    parameter(params, "speed", "projectileSpeed", 16),
                    parameter(params, "padding", "projectileHitRadius", 4),
                    sound(launch, "entity.blaze.shoot"), sound(impact, "entity.generic.explode"), (int) points);
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("ファイアボール宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.01, upper));
    }

    private static Sound sound(JsonObject object, String id) throws IOException {
        symbol(object, "sound", id);
        return new Sound((float) number(object, "volume", 0, 2), (float) number(object, "pitch", 0.5, 2));
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("ファイアボール宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("ファイアボール宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("ファイアボール宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("ファイアボール宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("ファイアボール宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("ファイアボール宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("ファイアボール宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        return new Resolved(range.resolve(resolved), radius.resolve(resolved), ratio.resolve(resolved),
                maxTargets.integer(resolved), speed.resolve(resolved), padding.resolve(resolved));
    }

    public Sound launch() { return launch; }
    public Sound explosion() { return explosion; }
    public int ringPoints() { return ringPoints; }
}
