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
import java.util.List;
import java.util.Set;

/** シールド実損・回復を共通の戦闘経路に任せる、検証済みの専用計画。 */
public final class ShieldDrainProgram {
    public static final String ID = "swordsman_shield_drain";
    public static final String HOOK = "compileShieldDrain";
    public record Fan(double forwardOffset, double height, List<Double> sizeRatios, int points) {
        public Fan { sizeRatios = List.copyOf(sizeRatios); }
    }
    public record Transfer(int frames, double height, double ringRadius, int ringPoints) {}
    public record Sounds(float sweepVolume, float sweepPitch, float arrivalVolume, float arrivalPitch) {}
    public record Plan(double range, double angle, int limit, double ratio, double shieldMultiplier,
                       double absorbRatio, Fan fan, Transfer transfer, Sounds sounds) {}

    private final Fan fan;
    private final Transfer transfer;
    private final Sounds sounds;

    private ShieldDrainProgram(Fan fan, Transfer transfer, Sounds sounds) {
        this.fan = fan;
        this.transfer = transfer;
        this.sounds = sounds;
    }

    public static ShieldDrainProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "targets", "strike", "fan", "transfer", "sounds");
            number(root, "version", 1, 1);
            symbol(root, "operation", "meleeShieldDrainCone");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var targets = object(root.get("targets"), "range", "angle", "limit");
            symbol(targets, "range", "range");
            symbol(targets, "angle", "targetAngle");
            symbol(targets, "limit", "maxTargets");
            var strike = object(root.get("strike"), "ratio", "multiplier", "absorb");
            symbol(strike, "ratio", "damageRatio");
            symbol(strike, "multiplier", "shieldBreakMultiplier");
            symbol(strike, "absorb", "shieldAbsorbRatio");
            var fan = object(root.get("fan"), "forwardOffset", "height", "near", "inner", "outer", "far", "points");
            var ratios = List.of(number(fan, "near", .01, 2), number(fan, "inner", .01, 2),
                    number(fan, "outer", .01, 2), number(fan, "far", .01, 2));
            for (int i = 1; i < ratios.size(); i++) if (ratios.get(i) <= ratios.get(i - 1)) throw invalid("扇の半径順序");
            var transfer = object(root.get("transfer"), "frames", "height", "ringRadius", "ringPoints");
            var sounds = object(root.get("sounds"), "sweepVolume", "sweepPitch", "arrivalVolume", "arrivalPitch");
            return new ShieldDrainProgram(new Fan(number(fan, "forwardOffset", 0, 3), number(fan, "height", -3, 3),
                    ratios, integer(fan, "points", 3, 64)),
                    new Transfer(integer(transfer, "frames", 1, 64), number(transfer, "height", 0, 4),
                            number(transfer, "ringRadius", .01, 8), integer(transfer, "ringPoints", 3, 64)),
                    new Sounds((float) number(sounds, "sweepVolume", 0, 2), (float) number(sounds, "sweepPitch", .5, 2),
                            (float) number(sounds, "arrivalVolume", 0, 2), (float) number(sounds, "arrivalPitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("シールドドレイン宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "range", 8), positive(params, "targetAngle", 110),
                positiveInt(params, "maxTargets", 8), positive(params, "damageRatio", .975),
                positive(params, "shieldBreakMultiplier", 3), Math.min(1d, positive(params, "shieldAbsorbRatio", .5)),
                fan, transfer, sounds);
    }

    private static double positive(JsonObject params, String key, double fallback) {
        if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value) && value > 0) return value;
        }
        return fallback;
    }

    private static int positiveInt(JsonObject params, String key, int fallback) {
        double value = positive(params, key, fallback);
        return value >= 1 && value <= Integer.MAX_VALUE && value == Math.rint(value) ? (int) value : fallback;
    }

    private static int integer(JsonObject object, String key, int lower, int upper) throws IOException {
        double count = number(object, key, lower, upper);
        if (count != Math.rint(count)) throw invalid(key);
        return (int) count;
    }

    private static JsonObject object(JsonElement raw, String... fields) throws IOException {
        if (!(raw instanceof JsonObject value) || !value.keySet().equals(Set.of(fields))) throw invalid("項目名");
        return value;
    }

    private static void symbol(JsonObject object, String key, String expected) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isString() || !raw.getAsString().equals(expected))
            throw invalid(key);
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber()) throw invalid(key);
        var number = raw.getAsBigDecimal();
        if (number.compareTo(BigDecimal.valueOf(low)) < 0 || number.compareTo(BigDecimal.valueOf(high)) > 0)
            throw invalid(key);
        return number.doubleValue();
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 4) throw invalid("階層");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var result = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (result.has(key)) throw invalid(key);
                    result.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield result;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw invalid("値");
        };
    }

    private static IOException invalid(String field) {
        return new IOException("シールドドレイン宣言の項目が不正です: " + field);
    }
}
