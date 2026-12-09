package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonArray;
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

/** プリズマティックダートの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class PrismaticDartProgram {
    private record Parameter(String key, double fallback) {
        private double resolve(JsonObject resolved) {
            if (resolved.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double number = raw.getAsDouble();
                if (Double.isFinite(number) && number > 0d) return number;
            }
            return fallback;
        }
    }
    public record Resolved(double range, double ratio, double speed, double padding) {}
    public record Ring(double forward, double radius) {}
    public record Impact(double radius, float volume, float pitch) {}

    private final Parameter range, ratio, speed, padding;
    private final Ring first, second;
    private final Impact impact;

    private PrismaticDartProgram(Parameter range, Parameter ratio, Parameter speed, Parameter padding,
                                 Ring first, Ring second, Impact impact) {
        this.range = range;
        this.ratio = ratio;
        this.speed = speed;
        this.padding = padding;
        this.first = first;
        this.second = second;
        this.impact = impact;
    }

    public static PrismaticDartProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("プリズマティックダート宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "before", "projectile", "afterDamage");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1)
                throw new IOException("プリズマティックダート宣言の版が不正です");
            symbol(root, "operation", "singleNeutralMagicProjectile");
            var params = object(root.get("parameters"), "range", "ratio", "speed", "padding");
            if (!(root.get("before") instanceof JsonArray before) || before.size() != 2)
                throw new IOException("プリズマティックダートの開始演出が不正です");
            var projectile = object(root.get("projectile"), "trail", "contact");
            symbol(projectile, "trail", "enchant");
            symbol(projectile, "contact", "enchanted_hit");
            var after = object(root.get("afterDamage"), "particle", "radius", "sound", "volume", "pitch");
            symbol(after, "particle", "enchant");
            symbol(after, "sound", "block.amethyst_block.break");
            return new PrismaticDartProgram(parameter(params, "range", "range", 128),
                    parameter(params, "ratio", "damageRatio", 100),
                    parameter(params, "speed", "projectileSpeed", 16),
                    parameter(params, "padding", "hitRadius", 4),
                    ring(before.get(0), "enchant"), ring(before.get(1), "end_rod"),
                    new Impact(number(after, "radius", 0.01, 4),
                            (float) number(after, "volume", 0, 2), (float) number(after, "pitch", 0.5, 2)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("プリズマティックダート宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.01, upper));
    }

    private static Ring ring(JsonElement value, String particle) throws IOException {
        var object = object(value, "particle", "forward", "radius");
        symbol(object, "particle", particle);
        return new Ring(number(object, "forward", 0, 4), number(object, "radius", 0.01, 4));
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("プリズマティックダート宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("プリズマティックダート宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("プリズマティックダート宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("プリズマティックダート宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("プリズマティックダート宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("プリズマティックダート宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                var array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    if (array.size() >= 2) throw new IOException("プリズマティックダートの演出数が上限を超えています");
                    array.add(read(reader, depth + 1));
                }
                reader.endArray();
                yield array;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("プリズマティックダート宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        return new Resolved(range.resolve(resolved), ratio.resolve(resolved), speed.resolve(resolved), padding.resolve(resolved));
    }

    public Ring first() { return first; }
    public Ring second() { return second; }
    public Impact impact() { return impact; }
}
