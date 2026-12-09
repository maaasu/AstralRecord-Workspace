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
import java.util.List;
import java.util.Set;

/** 発動スレッドではゲストを呼ばず、事前に確定したフレイムラッシュの宣言だけを読む。 */
public record FlameRushProgram(Defaults defaults, Sweep sweep, Strike strike) {
    public record Defaults(double range, double targetAngle, int maxTargets, double firstRatio, double secondRatio,
                           int secondHitDelayTicks, double burningChance, int burningDurationTicks) {}
    public record Sweep(double originForward, double originDown, double rangeForFullVisual, double maxAngle,
                        double angleSpan, int frames, int points, List<Double> radii, float volume, float pitch) {
        public Sweep { radii = List.copyOf(radii); }
    }
    public record Strike(double down, double up, double spacing, float volume, float pitch) {}

    public static FlameRushProgram parse(String input) throws IOException {
        if (input == null || input.length() > 4096) throw new IOException("Invalid Flame Rush declaration size");
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "defaults", "sweep", "strike");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root.get("version"), 1, 1) != 1
                    || !(root.get("operation") instanceof JsonPrimitive op) || !op.isString()
                    || !op.getAsString().equals("flameRushTwoHitsOnInitialTargets"))
                throw new IOException("Invalid Flame Rush version or operation");
            var d = object(root.get("defaults"), "range", "targetAngle", "maxTargets", "firstRatio", "secondRatio",
                    "secondHitDelayTicks", "burningChance", "burningDurationTicks");
            var h = object(root.get("sweep"), "originForward", "originDown", "rangeForFullVisual", "maxAngle",
                    "angleSpan", "frames", "points", "radii", "volume", "pitch");
            var v = object(root.get("strike"), "down", "up", "spacing", "volume", "pitch");
            if (!(h.get("radii") instanceof JsonArray radii) || radii.size() != 3)
                throw new IOException("Expected three Flame Rush sweep radii");
            return new FlameRushProgram(
                    new Defaults(number(d.get("range"), 0.01, 128), number(d.get("targetAngle"), 0.01, 180),
                            integer(d.get("maxTargets"), 1, 64), number(d.get("firstRatio"), 0.01, 100),
                            number(d.get("secondRatio"), 0.01, 100), integer(d.get("secondHitDelayTicks"), 0, 1200),
                            number(d.get("burningChance"), 0, 100), integer(d.get("burningDurationTicks"), 1, 12000)),
                    new Sweep(number(h.get("originForward"), 0, 4), number(h.get("originDown"), 0, 4),
                            number(h.get("rangeForFullVisual"), 0.01, 16), number(h.get("maxAngle"), 0, 180),
                            number(h.get("angleSpan"), 0.01, 360), integer(h.get("frames"), 1, 12),
                            integer(h.get("points"), 2, 24),
                            List.of(number(radii.get(0), 0.01, 16), number(radii.get(1), 0.01, 16),
                                    number(radii.get(2), 0.01, 16)),
                            (float) number(h.get("volume"), 0, 2), (float) number(h.get("pitch"), 0.5, 2)),
                    new Strike(number(v.get("down"), 0, 4), number(v.get("up"), 0, 4),
                            number(v.get("spacing"), 0.1, 2),
                            (float) number(v.get("volume"), 0, 2), (float) number(v.get("pitch"), 0.5, 2)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("Invalid Flame Rush declaration", malformed);
        }
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 4) throw new IOException("Flame Rush declaration nesting exceeds limit");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("Duplicate Flame Rush field");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                var array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    if (array.size() >= 3) throw new IOException("Flame Rush array exceeds limit");
                    array.add(read(reader, depth + 1));
                }
                reader.endArray();
                yield array;
            }
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            case STRING -> new JsonPrimitive(reader.nextString());
            default -> throw new IOException("Unsupported Flame Rush value");
        };
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("Unexpected Flame Rush fields");
        return object;
    }

    private static double number(JsonElement value, double low, double high) throws IOException {
        if (!(value instanceof JsonPrimitive raw) || !raw.isNumber()) throw new IOException("Expected Flame Rush number");
        var decimal = raw.getAsBigDecimal();
        if (decimal.compareTo(BigDecimal.valueOf(low)) < 0 || decimal.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("Flame Rush number out of range");
        return decimal.doubleValue();
    }

    private static int integer(JsonElement value, int low, int high) throws IOException {
        number(value, low, high);
        try {
            return value.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException malformed) {
            throw new IOException("Expected Flame Rush integer", malformed);
        }
    }
}
