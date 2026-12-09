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

/** 既存Flightから承認時に参照する踏みつけの型付き計画。 */
public final class ExeptStampProgram {
    public static final String ID = "swordsman_exept_stamp";
    public static final String HOOK = "compileExeptStamp";
    public record Sound(float volume, float pitch) {}
    public record Trail(double groundRise, double groundDrop, double floorGap, int cloudPoints, int critPoints, double critScale) {}
    public record Plan(double horizontal, double vertical, double dive, int timeout, double radius, double damage,
                       double slow, int slowTicks, Trail trail, Sound diveSound, Sound impactSound) {}

    private final Trail trail;
    private final Sound diveSound, impactSound;

    private ExeptStampProgram(Trail trail, Sound diveSound, Sound impactSound) {
        this.trail = trail;
        this.diveSound = diveSound;
        this.impactSound = impactSound;
    }

    public static ExeptStampProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "movement", "flight", "impact", "trail", "diveSound", "impactSound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "launchSneakDiveThenImpact");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var movement = object(root.get("movement"), "horizontal", "vertical", "dive", "timeout");
            symbol(movement, "horizontal", "launchHorizontalVelocity");
            symbol(movement, "vertical", "launchVerticalVelocity");
            symbol(movement, "dive", "diveVelocity");
            symbol(movement, "timeout", "maxFlightTicks");
            var flight = object(root.get("flight"), "trigger", "impact", "timeoutWins");
            symbol(flight, "trigger", "airborneSneakPressed");
            symbol(flight, "impact", "groundAfterDive");
            if (!(flight.get("timeoutWins") instanceof JsonPrimitive raw) || !raw.isBoolean() || !raw.getAsBoolean())
                throw invalid("timeoutWins");
            var impact = object(root.get("impact"), "radius", "damage", "slow", "slowTicks");
            symbol(impact, "radius", "radius");
            symbol(impact, "damage", "damageRatio");
            symbol(impact, "slow", "movementSpeedReduction");
            symbol(impact, "slowTicks", "movementSpeedDebuffDurationTicks");
            var trail = object(root.get("trail"), "groundRise", "groundDrop", "floorGap", "cloudPoints", "critPoints", "critScale");
            return new ExeptStampProgram(new Trail(number(trail, "groundRise", 0, 8), number(trail, "groundDrop", .01, 16),
                    number(trail, "floorGap", 0, 1), points(trail, "cloudPoints"), points(trail, "critPoints"),
                    number(trail, "critScale", .01, 2)), sound(root.get("diveSound")), sound(root.get("impactSound")));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("エクゼプトスタンプ宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "launchHorizontalVelocity", 1.3), positive(params, "launchVerticalVelocity", 1.05),
                positive(params, "diveVelocity", 2.4), positiveInt(params, "maxFlightTicks", 100),
                positive(params, "radius", 1), positive(params, "damageRatio", 1.1),
                positive(params, "movementSpeedReduction", 10), positiveInt(params, "movementSpeedDebuffDurationTicks", 100),
                trail, diveSound, impactSound);
    }

    private static Sound sound(JsonElement raw) throws IOException {
        var obj = object(raw, "volume", "pitch");
        return new Sound((float) number(obj, "volume", 0, 2), (float) number(obj, "pitch", .5, 2));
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

    private static int points(JsonObject object, String key) throws IOException {
        double count = number(object, key, 3, 64);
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
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            default -> throw invalid("値");
        };
    }

    private static IOException invalid(String field) {
        return new IOException("エクゼプトスタンプ宣言の項目が不正です: " + field);
    }
}
