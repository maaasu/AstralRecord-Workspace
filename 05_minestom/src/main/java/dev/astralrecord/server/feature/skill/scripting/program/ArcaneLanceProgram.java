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

/** アーケインランスの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class ArcaneLanceProgram {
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
    public record Resolved(double range, double ratio, double padding, int maxTargets) {}
    public record Muzzle(double maximumAdvance, double radius) {}
    public record Cadence(int interval, int travelFrames, int terminalFrames) {}
    public record Helix(int segments, double minimumDepth, double visibleLength,
                        double taperLength, double amplitude, double period) {}
    public record Tip(double maximumRetreat, double radius, double growth) {}

    private final Parameter range, ratio, padding, maxTargets;
    private final Muzzle muzzle;
    private final Cadence cadence;
    private final Helix helix;
    private final Tip tip;

    private ArcaneLanceProgram(Parameter range, Parameter ratio, Parameter padding, Parameter maxTargets,
                               Muzzle muzzle, Cadence cadence, Helix helix, Tip tip) {
        this.range = range;
        this.ratio = ratio;
        this.padding = padding;
        this.maxTargets = maxTargets;
        this.muzzle = muzzle;
        this.cadence = cadence;
        this.helix = helix;
        this.tip = tip;
    }

    public static ArcaneLanceProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("アーケインランス宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "muzzle", "cadence", "helix", "tip");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1)
                throw new IOException("アーケインランス宣言の版が不正です");
            symbol(root, "operation", "neutralMagicLineBeforeVisuals");
            var params = object(root.get("parameters"), "range", "ratio", "padding", "maxTargets");
            var muzzle = object(root.get("muzzle"), "particle", "maximumAdvance", "radius");
            symbol(muzzle, "particle", "enchant");
            var cadence = object(root.get("cadence"), "interval", "travelFrames", "terminalFrames");
            var helix = object(root.get("helix"), "strandOrder", "segments", "minimumDepth",
                    "visibleLength", "taperLength", "amplitude", "period");
            symbol(helix, "strandOrder", "enchantElectricSparkEndRod");
            var tip = object(root.get("tip"), "particle", "maximumRetreat", "radius", "growth");
            symbol(tip, "particle", "end_rod");
            var limit = parameter(params, "maxTargets", "maxTargets", 64);
            if (limit.fallback < 1 || limit.fallback != Math.rint(limit.fallback))
                throw new IOException("アーケインランスの対象数の既定値は整数が必要です");
            return new ArcaneLanceProgram(parameter(params, "range", "range", 128),
                    parameter(params, "ratio", "damageRatio", 100), parameter(params, "padding", "hitRadius", 4), limit,
                    new Muzzle(number(muzzle, "maximumAdvance", 0, 4), number(muzzle, "radius", 0.01, 4)),
                    new Cadence(integer(cadence, "interval", 8), integer(cadence, "travelFrames", 12),
                            integer(cadence, "terminalFrames", 8)),
                    new Helix(integer(helix, "segments", 16), number(helix, "minimumDepth", 0, 8),
                            number(helix, "visibleLength", 0.01, 16), number(helix, "taperLength", 0.01, 8),
                            number(helix, "amplitude", 0, 4), number(helix, "period", 0.01, 16)),
                    new Tip(number(tip, "maximumRetreat", 0, 4), number(tip, "radius", 0.01, 4),
                            number(tip, "growth", 0, 1)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("アーケインランス宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.01, upper));
    }

    private static int integer(JsonObject object, String key, int upper) throws IOException {
        double n = number(object, key, 1, upper);
        if (n != Math.rint(n)) throw new IOException("アーケインランス宣言の個数は整数が必要です: " + key);
        return (int) n;
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("アーケインランス宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("アーケインランス宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("アーケインランス宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("アーケインランス宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("アーケインランス宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("アーケインランス宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("アーケインランス宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        return new Resolved(range.resolve(resolved), ratio.resolve(resolved), padding.resolve(resolved), maxTargets.integer(resolved));
    }

    public Muzzle muzzle() { return muzzle; }
    public Cadence cadence() { return cadence; }
    public Helix helix() { return helix; }
    public Tip tip() { return tip; }
}
