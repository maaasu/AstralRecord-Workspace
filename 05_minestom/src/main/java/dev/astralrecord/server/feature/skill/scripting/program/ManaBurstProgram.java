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

/** マナバーストの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class ManaBurstProgram {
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
    public record Resolved(double range, double angle, double ratio, int limit) {}
    public record Visual(double forwardOffset, double verticalOffset, double minExtent,
                         double firstRing, double secondRing, int points, float volume, float pitch) {}

    private final Parameter range, angle, ratio, limit;
    private final Visual visual;

    private ManaBurstProgram(Parameter range, Parameter angle, Parameter ratio, Parameter limit, Visual visual) {
        this.range = range;
        this.angle = angle;
        this.ratio = ratio;
        this.limit = limit;
        this.visual = visual;
    }

    public static ManaBurstProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("マナバースト宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "damage", "visual");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1)
                throw new IOException("マナバースト宣言の版が不正です");
            symbol(root, "operation", "wallClippedWaveThenVisibleCone");
            symbol(root, "damage", "magicNeutral");
            var params = object(root.get("parameters"), "range", "angle", "ratio", "limit");
            var view = object(root.get("visual"), "forwardOffset", "verticalOffset", "minExtent",
                    "firstRing", "secondRing", "points", "wave", "hit", "sound", "volume", "pitch");
            symbol(view, "wave", "enchant");
            symbol(view, "hit", "enchanted_hit");
            symbol(view, "sound", "block.amethyst_block.chime");
            var limit = parameter(params, "limit", "maxTargets", 64);
            if (limit.fallback < 1 || limit.fallback != Math.rint(limit.fallback))
                throw new IOException("マナバーストの最大対象数は整数が必要です");
            double first = number(view, "firstRing", 0.01, 16);
            double second = number(view, "secondRing", first, 32);
            return new ManaBurstProgram(parameter(params, "range", "range", 64),
                    parameter(params, "angle", "angle", 180), parameter(params, "ratio", "damageRatio", 100), limit,
                    new Visual(number(view, "forwardOffset", 0, 2), number(view, "verticalOffset", -2, 2),
                            number(view, "minExtent", 0.01, 2), first, second, integer(view, "points", 64, 2),
                            (float) number(view, "volume", 0, 2), (float) number(view, "pitch", 0.5, 2)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("マナバースト宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.01, upper));
    }

    private static int integer(JsonObject object, String key, int upper, int lower) throws IOException {
        double n = number(object, key, lower, upper);
        if (n != Math.rint(n)) throw new IOException("マナバースト宣言の個数は整数が必要です: " + key);
        return (int) n;
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("マナバースト宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("マナバースト宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("マナバースト宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("マナバースト宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("マナバースト宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("マナバースト宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("マナバースト宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        return new Resolved(range.resolve(resolved), Math.min(180, angle.resolve(resolved)),
                ratio.resolve(resolved), limit.integer(resolved));
    }

    public Visual visual() { return visual; }
}
