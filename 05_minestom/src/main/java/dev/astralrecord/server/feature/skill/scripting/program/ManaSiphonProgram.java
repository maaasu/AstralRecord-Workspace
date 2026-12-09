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

/** マナサイフォンの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class ManaSiphonProgram {
    private record Parameter(String key, double fallback) {
        private double resolve(JsonObject resolved) {
            if (resolved.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double number = raw.getAsDouble();
                if (Double.isFinite(number) && number > 0d) return number;
            }
            return fallback;
        }
    }
    public record Resolved(double range, double ratio, double speed, double padding, double mana) {}
    public record Impact(float volume, float pitch) {}

    private final Parameter range, ratio, speed, padding, mana;
    private final double castRadius;
    private final Impact impact;

    private ManaSiphonProgram(Parameter range, Parameter ratio, Parameter speed, Parameter padding,
                              Parameter mana, double castRadius, Impact impact) {
        this.range = range;
        this.ratio = ratio;
        this.speed = speed;
        this.padding = padding;
        this.mana = mana;
        this.castRadius = castRadius;
        this.impact = impact;
    }

    public static ManaSiphonProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("マナサイフォン宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "before", "projectile", "afterDamage");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1)
                throw new IOException("マナサイフォン宣言の版が不正です");
            symbol(root, "operation", "singleNeutralMagicProjectile");
            var params = object(root.get("parameters"), "range", "ratio", "speed", "padding", "mana");
            var before = object(root.get("before"), "particle", "radius");
            symbol(before, "particle", "snowflake");
            var projectile = object(root.get("projectile"), "trail", "contact");
            symbol(projectile, "trail", "snowflake");
            symbol(projectile, "contact", "enchanted_hit");
            var after = object(root.get("afterDamage"), "result", "resource", "sound", "volume", "pitch");
            symbol(after, "result", "reportedDamage");
            symbol(after, "resource", "fixedCasterMana");
            symbol(after, "sound", "block.enchantment_table.use");
            return new ManaSiphonProgram(parameter(params, "range", "range", 128),
                    parameter(params, "ratio", "damageRatio", 100),
                    parameter(params, "speed", "projectileSpeed", 16),
                    parameter(params, "padding", "hitRadius", 4),
                    parameter(params, "mana", "manaRecovery", 100_000), number(before, "radius", 0.01, 4),
                    new Impact((float) number(after, "volume", 0, 2), (float) number(after, "pitch", 0.5, 2)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("マナサイフォン宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.01, upper));
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("マナサイフォン宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("マナサイフォン宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("マナサイフォン宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("マナサイフォン宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("マナサイフォン宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("マナサイフォン宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("マナサイフォン宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        return new Resolved(range.resolve(resolved), ratio.resolve(resolved), speed.resolve(resolved), padding.resolve(resolved), mana.resolve(resolved));
    }

    public double castRadius() { return castRadius; }
    public Impact impact() { return impact; }
}
