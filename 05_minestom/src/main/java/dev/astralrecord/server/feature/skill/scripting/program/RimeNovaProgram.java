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

/** ゲストを保持せず、ライムノヴァ1件の事前検証済み宣言だけを固定する。 */
public record RimeNovaProgram(Defaults defaults, Waves waves, Sigil sigil, Crystals crystals, Sounds sounds) {
    public record Defaults(double radius, double ratio, double burningMultiplier, double conditionChance,
                           int frozenTicks, int chilledTicks, int maxTargets) {}
    public record Waves(double centerHeight, int frames, int hitFrames, int interval,
                        int snowPoints, int rodPoints, double rodHeight) {}
    public record Sigil(int spokes, double down, double length, double spacing, double branchAt,
                        double branchLength, double branchSpacing) {}
    public record Crystals(int count, double width, double height, double baseLift, double lift,
                           double yawStep, double tilt) {}
    public record Sounds(float startVolume, float startPitch, float waveVolume, float wavePitch,
                         float steamVolume, float steamPitch) {}

    public static RimeNovaProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw new IOException("Invalid Rime Nova declaration size");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "defaults", "waves", "sigil", "crystals", "sounds");
            if (reader.peek() != JsonToken.END_DOCUMENT || number(root, "version", 1, 1) != 1
                    || !(root.get("operation") instanceof JsonPrimitive op) || !op.isString()
                    || !op.getAsString().equals("fixedOriginRimeWaves"))
                throw new IOException("Invalid Rime Nova version or operation");
            var d = object(root.get("defaults"), "radius", "ratio", "burningMultiplier", "conditionChance",
                    "frozenTicks", "chilledTicks", "maxTargets");
            var w = object(root.get("waves"), "centerHeight", "frames", "hitFrames", "interval",
                    "snowPoints", "rodPoints", "rodHeight");
            var s = object(root.get("sigil"), "spokes", "down", "length", "spacing", "branchAt", "branchLength", "branchSpacing");
            var c = object(root.get("crystals"), "count", "width", "height", "baseLift", "lift", "yawStep", "tilt");
            var a = object(root.get("sounds"), "startVolume", "startPitch", "waveVolume", "wavePitch",
                    "steamVolume", "steamPitch");
            int frames = integer(w, "frames", 2, 16);
            double length = number(s, "length", 0.1, 4);
            return new RimeNovaProgram(
                    new Defaults(number(d, "radius", 0.1, 32), number(d, "ratio", 0.01, 100),
                            number(d, "burningMultiplier", 0.01, 10), number(d, "conditionChance", 0, 100),
                            integer(d, "frozenTicks", 1, 12000), integer(d, "chilledTicks", 1, 12000),
                            integer(d, "maxTargets", 1, 64)),
                    new Waves(number(w, "centerHeight", 0, 4), frames, integer(w, "hitFrames", 1, frames),
                            integer(w, "interval", 1, 10), integer(w, "snowPoints", 3, 64),
                            integer(w, "rodPoints", 3, 64), number(w, "rodHeight", 0, 4)),
                    new Sigil(integer(s, "spokes", 1, 8), number(s, "down", 0, 2), length,
                            number(s, "spacing", 0.1, 2), number(s, "branchAt", 0, length),
                            number(s, "branchLength", 0.1, 2), number(s, "branchSpacing", 0.1, 2)),
                    new Crystals(integer(c, "count", 1, 8), number(c, "width", 0.01, 2), number(c, "height", 0.01, 3),
                            number(c, "baseLift", 0, 3), number(c, "lift", 0, 3),
                            number(c, "yawStep", 0, 1), number(c, "tilt", -1, 1)),
                    new Sounds((float) number(a, "startVolume", 0, 2), (float) number(a, "startPitch", 0.5, 2),
                            (float) number(a, "waveVolume", 0, 2), (float) number(a, "wavePitch", 0.5, 2),
                            (float) number(a, "steamVolume", 0, 2), (float) number(a, "steamPitch", 0.5, 2)));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("Invalid Rime Nova declaration", malformed);
        }
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 3) throw new IOException("Rime Nova declaration nesting exceeds limit");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (object.has(key)) throw new IOException("Duplicate Rime Nova field");
                    object.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            case STRING -> new JsonPrimitive(reader.nextString());
            default -> throw new IOException("Unsupported Rime Nova value");
        };
    }

    private static JsonObject object(JsonElement value, String... keys) throws IOException {
        if (!(value instanceof JsonObject object) || !object.keySet().equals(Set.of(keys)))
            throw new IOException("Unexpected Rime Nova fields");
        return object;
    }

    private static double number(JsonObject object, String key, double low, double high) throws IOException {
        if (!(object.get(key) instanceof JsonPrimitive raw) || !raw.isNumber())
            throw new IOException("Expected Rime Nova number: " + key);
        var value = raw.getAsBigDecimal();
        if (value.compareTo(BigDecimal.valueOf(low)) < 0 || value.compareTo(BigDecimal.valueOf(high)) > 0)
            throw new IOException("Rime Nova number out of range: " + key);
        return value.doubleValue();
    }

    private static int integer(JsonObject object, String key, int low, int high) throws IOException {
        number(object, key, low, high);
        try {
            return object.get(key).getAsBigDecimal().intValueExact();
        } catch (ArithmeticException malformed) {
            throw new IOException("Expected Rime Nova integer: " + key, malformed);
        }
    }
}
