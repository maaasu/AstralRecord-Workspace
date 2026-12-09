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
import java.math.RoundingMode;
import java.util.Set;

/** マナヴェールの宣言だけを固定する。ゲスト環境・マスター・プレイヤー参照を保持しない。 */
public final class ManaVeilProgram {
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
    public record Resolved(int duration, double incomingReduction, double outgoingScalar, double manaRegen) {}
    public record Visual(int interval, int points, int rodEvery, double baseHeight, double height,
                         double baseRadius, double bulge, double anglePerFrame, float volume, float pitch) {}

    private final Parameter duration, incoming, outgoing, recovery;
    private final Visual visual;

    private ManaVeilProgram(Parameter duration, Parameter incoming, Parameter outgoing, Parameter recovery, Visual visual) {
        this.duration = duration;
        this.incoming = incoming;
        this.outgoing = outgoing;
        this.recovery = recovery;
        this.visual = visual;
    }

    public static ManaVeilProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("マナヴェール宣言が上限を超えています");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "modifiers", "visual");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1)
                throw new IOException("マナヴェール宣言の版が不正です");
            symbol(root, "operation", "replacePositiveCasterBuff");
            symbol(root, "modifiers", "incomingPercentHalfUp8OutgoingFinalScalarManaRegenFlat");
            var params = object(root.get("parameters"), "duration", "incoming", "outgoing", "recovery");
            var view = object(root.get("visual"), "interval", "points", "rodEvery", "baseHeight", "height",
                    "baseRadius", "bulge", "anglePerFrame", "sound", "volume", "pitch");
            symbol(view, "sound", "block.amethyst_block.resonate");
            var duration = parameter(params, "duration", "durationTicks", 72_000);
            if (duration.fallback < 1 || duration.fallback != Math.rint(duration.fallback))
                throw new IOException("マナヴェールの持続時間は整数が必要です");
            return new ManaVeilProgram(duration, parameter(params, "incoming", "incomingMultiplier", 1),
                    parameter(params, "outgoing", "outgoingMultiplier", 1),
                    parameter(params, "recovery", "manaRegenBonus", 100),
                    new Visual(integer(view, "interval", 20, 2), integer(view, "points", 64, 2),
                            integer(view, "rodEvery", 24, 1),
                            number(view, "baseHeight", 0, 4), number(view, "height", 0, 4),
                            number(view, "baseRadius", 0.01, 4), number(view, "bulge", 0, 2),
                            number(view, "anglePerFrame", 0, Math.PI), (float) number(view, "volume", 0, 2),
                            (float) number(view, "pitch", 0.5, 2)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("マナヴェール宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.01, upper));
    }

    private static int integer(JsonObject object, String key, int upper, int lower) throws IOException {
        double n = number(object, key, lower, upper);
        if (n != Math.rint(n)) throw new IOException("マナヴェール宣言の個数は整数が必要です: " + key);
        return (int) n;
    }

    private static void symbol(JsonObject object, String key, String value) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(value))
            throw new IOException("マナヴェール宣言の識別子が不正です: " + key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("マナヴェール宣言に数値がありません: " + key);
        BigDecimal decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("マナヴェール宣言の数値が範囲外です: " + key);
        return decimal.doubleValue();
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("マナヴェール宣言に過不足のある項目があります");
        return object;
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 6) throw new IOException("マナヴェール宣言の階層が上限を超えています");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("マナヴェール宣言に同じ項目があります");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw new IOException("マナヴェール宣言に未対応の値があります");
        };
    }

    public Resolved resolve(JsonObject resolved) {
        double intake = Math.min(1, incoming.resolve(resolved));
        double finalDamage = Math.min(1, outgoing.resolve(resolved));
        double reduction = BigDecimal.ONE.subtract(BigDecimal.valueOf(intake)).movePointRight(2)
                .setScale(8, RoundingMode.HALF_UP).doubleValue();
        return new Resolved(duration.integer(resolved), reduction, finalDamage - 1, recovery.resolve(resolved));
    }

    public Visual visual() { return visual; }
}
