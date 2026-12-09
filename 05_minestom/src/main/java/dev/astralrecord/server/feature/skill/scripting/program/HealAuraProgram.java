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

/** ヒールオーラの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class HealAuraProgram {
    private record Parameter(String key, double fallback) {
        private double resolve(JsonObject resolved) {
            if (resolved.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double number = raw.getAsDouble();
                if (Double.isFinite(number) && number > 0d) return number;
            }
            return fallback;
        }
    }
    public record Resolved(double radius, double height, double minimum, double percent) {
        public boolean contains(double dx, double dy, double dz) {
            return dx * dx + dz * dz <= radius * radius && Math.abs(dy) <= height;
        }

        public double baseAmount(double currentHp) {
            return Math.max(minimum, currentHp * percent / 100d);
        }
    }
    public record Cues(int ringPoints, double casterHeartHeight, double healedHeartHeight) {}

    private final Parameter radius, height, minimum, percent;
    private final Cues cues;

    private HealAuraProgram(Parameter radius, Parameter height, Parameter minimum, Parameter percent, Cues cues) {
        this.radius = radius;
        this.height = height;
        this.minimum = minimum;
        this.percent = percent;
        this.cues = cues;
    }

    public static HealAuraProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("ヒールオーラ宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "schemaVersion", "phase", "targeting", "order", "baseAmount",
                    "parameters", "before", "afterApplied");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "schemaVersion", 1, 1) != 1)
                throw new IOException("ヒールオーラ宣言の版が不正です");
            symbol(root, "phase", "healAuraBeforeSettlement");
            symbol(root, "targeting", "inclusiveCylinder");
            symbol(root, "order", "uuidLexicographic");
            symbol(root, "baseAmount", "maxFlatOrCurrentHpPercent");
            var params = object(root.get("parameters"), "radius", "height", "minimum", "percent");
            if (!(root.get("before") instanceof JsonArray before) || before.size() != 2)
                throw new IOException("ヒールオーラの開始演出が不正です");
            var ring = object(before.get(0), "visual", "particle", "points", "radius");
            symbol(ring, "visual", "ringAtCasterFeet");
            symbol(ring, "particle", "end_rod");
            symbol(ring, "radius", "resolvedRadius");
            double points = number(ring, "points", 3, 128);
            if (points != Math.rint(points)) throw new IOException("ヒールオーラの円の粒子数が不正です");
            return new HealAuraProgram(parameter(params, "radius", "radius", 64),
                    parameter(params, "height", "height", 64), parameter(params, "minimum", "healAmount", 100_000),
                    parameter(params, "percent", "healPercent", 100_000),
                    new Cues((int) points, heart(before.get(1), "pointAboveCaster"), heart(root.get("afterApplied"), "pointAboveTarget")));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("ヒールオーラ宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.01, upper));
    }

    private static double heart(JsonElement value, String visual) throws IOException {
        var object = object(value, "visual", "particle", "height");
        symbol(object, "visual", visual);
        symbol(object, "particle", "heart");
        return number(object, "height", 0, 4);
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("ヒールオーラ宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("ヒールオーラ宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("ヒールオーラ宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("ヒールオーラ宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("ヒールオーラ宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("ヒールオーラ宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                var array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    if (array.size() >= 2) throw new IOException("ヒールオーラの演出数が上限を超えています");
                    array.add(read(reader, depth + 1));
                }
                reader.endArray();
                yield array;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("ヒールオーラ宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        return new Resolved(radius.resolve(resolved), height.resolve(resolved), minimum.resolve(resolved), percent.resolve(resolved));
    }

    public Cues cues() { return cues; }
}
