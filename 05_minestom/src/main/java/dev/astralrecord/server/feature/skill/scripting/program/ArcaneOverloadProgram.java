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

/** アーケインオーバーロードの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class ArcaneOverloadProgram {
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
    public record Resolved(double threshold, double ratio, double multiplier, double radius, int limit, double range) {
        public boolean empowered(double manaRatio) { return manaRatio >= threshold; }

        public double appliedRatio(boolean isEmpowered) { return ratio * (isEmpowered ? multiplier : 1); }
    }

    public record Blast(double height, float volume, float normalPitch, float empoweredPitch) {}
    public record Waves(int frames, int interval, int primaryPoints, int secondaryPoints,
                        double secondaryHeight, double secondaryScale) {}

    private final Parameter threshold, ratio, multiplier, radius, limit, range;
    private final Blast blast;
    private final Waves waves;

    private ArcaneOverloadProgram(Parameter threshold, Parameter ratio, Parameter multiplier, Parameter radius,
                                  Parameter limit, Parameter range, Blast blast, Waves waves) {
        this.threshold = threshold;
        this.ratio = ratio;
        this.multiplier = multiplier;
        this.radius = radius;
        this.limit = limit;
        this.range = range;
        this.blast = blast;
        this.waves = waves;
    }

    public static ArcaneOverloadProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("アーケインオーバーロード宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "manaPolicy", "parameters", "blast", "waves");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1)
                throw new IOException("アーケインオーバーロード宣言の版が不正です");
            symbol(root, "operation", "immediateNeutralMagicGroundBurst");
            symbol(root, "manaPolicy", "atLeastThresholdBeforeSettlement");
            var params = object(root.get("parameters"), "threshold", "ratio", "multiplier", "radius", "limit", "range");
            var blast = object(root.get("blast"), "particle", "height", "sound", "volume", "normalPitch", "empoweredPitch");
            symbol(blast, "particle", "explosion");
            symbol(blast, "sound", "block.amethyst_block.resonate");
            var waves = object(root.get("waves"), "frames", "interval", "primaryPoints", "secondaryPoints",
                    "secondaryHeight", "secondaryScale", "normal", "empowered", "secondary");
            symbol(waves, "normal", "enchant");
            symbol(waves, "empowered", "end_rod");
            symbol(waves, "secondary", "enchanted_hit");
            var limit = parameter(params, "limit", "maxTargets", 64);
            if (limit.fallback < 1 || limit.fallback != Math.rint(limit.fallback))
                throw new IOException("アーケインオーバーロードの対象数は整数が必要です");
            return new ArcaneOverloadProgram(parameter(params, "threshold", "manaThreshold", 1),
                    parameter(params, "ratio", "damageRatio", 100), parameter(params, "multiplier", "empoweredMultiplier", 10),
                    parameter(params, "radius", "radius", 32), limit, parameter(params, "range", "range", 128),
                    new Blast(number(blast, "height", 0, 4), (float) number(blast, "volume", 0, 2),
                            (float) number(blast, "normalPitch", 0.5, 2), (float) number(blast, "empoweredPitch", 0.5, 2)),
                    new Waves(integer(waves, "frames", 12), integer(waves, "interval", 12),
                            integer(waves, "primaryPoints", 48), integer(waves, "secondaryPoints", 48),
                            number(waves, "secondaryHeight", 0, 4), number(waves, "secondaryScale", 0.01, 2)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("アーケインオーバーロード宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.01, upper));
    }

    private static int integer(JsonObject object, String key, int upper) throws IOException {
        double n = number(object, key, 1, upper);
        if (n != Math.rint(n)) throw new IOException("アーケインオーバーロード宣言の個数は整数が必要です: " + key);
        return (int) n;
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("アーケインオーバーロード宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("アーケインオーバーロード宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("アーケインオーバーロード宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("アーケインオーバーロード宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("アーケインオーバーロード宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("アーケインオーバーロード宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("アーケインオーバーロード宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        return new Resolved(threshold.resolve(resolved), ratio.resolve(resolved), multiplier.resolve(resolved),
                radius.resolve(resolved), limit.integer(resolved), range.resolve(resolved));
    }

    public Blast blast() { return blast; }
    public Waves waves() { return waves; }
}
