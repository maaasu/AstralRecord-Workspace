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

/** 読み込み時だけ宣言を評価する。発動時は解決済みマスターと不変の型付き値だけを参照する。 */
public final class ArrowRainProgram {
    public static final String ID = "hunter_arrow_rain";
    public static final String HOOK = "compileArrowRain";

    private record Parameter(String key, double fallback) {
        public double resolve(JsonObject params) {
            if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double value = raw.getAsDouble();
                if (Double.isFinite(value) && value > 0) return value;
            }
            return fallback;
        }
    }

    public record Opening(double speed, double gravity, int ticks, double range, double padding,
                          double damage, double shieldMultiplier, float volume, float pitch) {}
    public record RainPattern(double gravity, int arrowsPerTick, int maximumArrows, double sourceHeight,
                              double sourceRadius, double minJitter, double maxJitter, int minFlight,
                              int maxFlightExclusive, int groundAbove, int groundBelow, double ringHeight,
                              int ringMinimum, int ringDensity) {}
    public record RainPlan(double radius, int arrows, double damage, double padding, double shieldMultiplier,
                           RainPattern pattern) {}
    public record CastPlan(Opening opening, RainPlan rain) {}

    private final Parameter openingSpeed, range, openingPadding, radius, arrows, padding;
    private final double openingDamage, rainDamage, openingGravity, shieldMultiplier;
    private final int openingTicks;
    private final float volume, pitch;
    private final RainPattern pattern;

    private ArrowRainProgram(Parameter openingSpeed, Parameter range, Parameter openingPadding, Parameter radius,
                             Parameter arrows, Parameter padding, double openingDamage, double rainDamage,
                             double openingGravity, int openingTicks, float volume, float pitch,
                             RainPattern pattern, double shieldMultiplier) {
        this.openingSpeed = openingSpeed;
        this.range = range;
        this.openingPadding = openingPadding;
        this.radius = radius;
        this.arrows = arrows;
        this.padding = padding;
        this.openingDamage = openingDamage;
        this.rainDamage = rainDamage;
        this.openingGravity = openingGravity;
        this.openingTicks = openingTicks;
        this.volume = volume;
        this.pitch = pitch;
        this.pattern = pattern;
        this.shieldMultiplier = shieldMultiplier;
    }

    public static ArrowRainProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "opening", "rain", "shieldMultiplier");
            number(root, "version", 1, 1);
            symbol(root, "operation", "openingAndInheritedRain");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var p = object(root.get("parameters"), "openingSpeed", "range", "openingPadding", "radius", "arrows", "padding", "ratios");
            var ratios = object(p.get("ratios"), "key", "opening", "rain");
            symbol(ratios, "key", "damageRatios");
            var o = object(root.get("opening"), "gravity", "ticks", "volume", "pitch");
            var r = object(root.get("rain"), "gravity", "arrowsPerTick", "maximumArrows", "sourceHeight", "sourceRadius",
                    "minJitter", "maxJitter", "minFlight", "maxFlightExclusive", "groundAbove", "groundBelow",
                    "ringHeight", "ringMinimum", "ringDensity");
            var arrowCount = parameter(p, "arrows", "arrowCount", 96);
            if (arrowCount.fallback < 1 || arrowCount.fallback != Math.rint(arrowCount.fallback)) throw invalid("arrowCount");
            int minFlight = integer(r, "minFlight", 1, 40);
            int maxFlight = integer(r, "maxFlightExclusive", minFlight + 1, 48);
            double jitterMin = number(r, "minJitter", -2, 0);
            double jitterMax = number(r, "maxJitter", 0, 2);
            if (jitterMax <= jitterMin) throw invalid("maxJitter");
            var pattern = new RainPattern(number(r, "gravity", 0, 1), integer(r, "arrowsPerTick", 1, 8),
                    integer(r, "maximumArrows", 1, 96), number(r, "sourceHeight", 0, 12),
                    number(r, "sourceRadius", 0, 4), jitterMin, jitterMax, minFlight, maxFlight,
                    integer(r, "groundAbove", 0, 16), integer(r, "groundBelow", 1, 64), number(r, "ringHeight", 0, 1),
                    integer(r, "ringMinimum", 3, 64), integer(r, "ringDensity", 1, 16));
            return new ArrowRainProgram(parameter(p, "openingSpeed", "openingSpeed", 16),
                    parameter(p, "range", "range", 128), parameter(p, "openingPadding", "openingHitRadius", 4),
                    parameter(p, "radius", "radius", 32), arrowCount, parameter(p, "padding", "rainHitRadius", 4),
                    number(ratios, "opening", .000001, 100), number(ratios, "rain", .000001, 100),
                    number(o, "gravity", 0, 1), integer(o, "ticks", 1, 120), (float) number(o, "volume", 0, 2),
                    (float) number(o, "pitch", .5, 2), pattern, number(root, "shieldMultiplier", 0, 2));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("アローレイン宣言を読み取れません", bad);
        }
    }

    public CastPlan resolve(JsonObject params) {
        double n = arrows.resolve(params);
        int count = n >= 1 && n <= Integer.MAX_VALUE && n == Math.rint(n) ? (int) n : (int) arrows.fallback;
        var opening = new Opening(openingSpeed.resolve(params), openingGravity, openingTicks, range.resolve(params),
                openingPadding.resolve(params), ratio(params, 0, openingDamage), shieldMultiplier, volume, pitch);
        var rain = new RainPlan(radius.resolve(params), Math.min(pattern.maximumArrows, count),
                ratio(params, 1, rainDamage), padding.resolve(params), shieldMultiplier, pattern);
        return new CastPlan(opening, rain);
    }

    private static double ratio(JsonObject params, int index, double fallback) {
        if (params.get("damageRatios") instanceof com.google.gson.JsonArray ratios && index < ratios.size()
                && ratios.get(index) instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value) && value > 0) return value;
        }
        return fallback;
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", .000001, upper));
    }

    private static int integer(JsonObject object, String key, int low, int high) throws IOException {
        double value = number(object, key, low, high);
        if (value != Math.rint(value)) throw invalid(key);
        return (int) value;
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
        return new IOException("アローレイン宣言の項目が不正です: " + field);
    }
}
