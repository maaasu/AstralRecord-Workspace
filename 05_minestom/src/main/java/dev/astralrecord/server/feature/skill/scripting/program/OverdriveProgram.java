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

/** 自己強化と追従演出を候補世代で検証し、不変の計画に固定する。 */
public final class OverdriveProgram {
    public static final String ID = "swordmaster_overdrive";
    public static final String HOOK = "compileOverdrive";
    public record Ring(double height, double radius, int points) {}
    public record Slash(double height, double radius, double sweep, double rise, int segments, int quarterTurns) {}
    public record Sound(double height, float volume, float pitch) {}
    public record Plan(int duration, double outgoingMultiplier, double incomingMultiplier,
                       int interval, Ring ring, Slash slash, Sound sound) {}

    private final int interval;
    private final Ring ring;
    private final Slash slash;
    private final Sound sound;

    private OverdriveProgram(int interval, Ring ring, Slash slash, Sound sound) {
        this.interval = interval;
        this.ring = ring;
        this.slash = slash;
        this.sound = sound;
    }

    public static OverdriveProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "buff", "interval", "ring", "slash", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "selfFinalDamageBuffWithFollowingCues");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var buff = object(root.get("buff"), "duration", "outgoing", "incoming");
            symbol(buff, "duration", "durationTicks");
            symbol(buff, "outgoing", "outgoingMultiplier");
            symbol(buff, "incoming", "incomingMultiplier");
            var ring = object(root.get("ring"), "height", "radius", "points");
            var slash = object(root.get("slash"), "height", "radius", "sweep", "rise", "segments", "quarterTurns");
            var sound = object(root.get("sound"), "height", "volume", "pitch");
            return new OverdriveProgram(integer(root, "interval", 1, 1200),
                    new Ring(number(ring, "height", 0, 3), number(ring, "radius", .01, 8), integer(ring, "points", 3, 64)),
                    new Slash(number(slash, "height", 0, 3), number(slash, "radius", .01, 8),
                            number(slash, "sweep", .01, 360), number(slash, "rise", 0, 3),
                            integer(slash, "segments", 1, 64), integer(slash, "quarterTurns", -4, 4)),
                    new Sound(number(sound, "height", 0, 3), (float) number(sound, "volume", 0, 2),
                            (float) number(sound, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("オーバードライブ宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positiveInt(params, "durationTicks", 80), positive(params, "outgoingMultiplier", 1.2),
                positive(params, "incomingMultiplier", 1.15), interval, ring, slash, sound);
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
        return new IOException("オーバードライブ宣言の項目が不正です: " + field);
    }
}
