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

/** 氷の竜巻の有効期間・中心と位相を実行器へ渡す型付き計画。 */
public final class FrostBlizzardProgram {
    public static final String ID = "mage_frost_blizzard";
    public static final String HOOK = "compileFrostBlizzard";
    public record Pattern(double startDistance, double clearance, double minSpawnDistance, int displays,
                          int spiralEvery, int motionEvery, double floorOffset, int ringPoints) {}
    public record Sound(float volume, float pitch) {}
    public record Plan(double damage, double radius, double height, double speed, double orbit, double inward, double vertical,
                       int limit, int damageInterval, int duration, Pattern pattern, Sound sound) {}

    private final Pattern pattern;
    private final Sound sound;

    private FrostBlizzardProgram(Pattern pattern, Sound sound) {
        this.pattern = pattern;
        this.sound = sound;
    }

    public static FrostBlizzardProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "pattern", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "advancingIceVortex");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var p = object(root.get("parameters"), "damage", "radius", "height", "speed", "orbit", "inward", "vertical",
                    "limit", "damageInterval", "duration");
            symbol(p, "damage", "damageRatio");
            symbol(p, "radius", "radius");
            symbol(p, "height", "height");
            symbol(p, "speed", "movementSpeed");
            symbol(p, "orbit", "orbitVelocity");
            symbol(p, "inward", "inwardVelocity");
            symbol(p, "vertical", "verticalVelocity");
            symbol(p, "limit", "maxTargets");
            symbol(p, "damageInterval", "damageIntervalTicks");
            symbol(p, "duration", "durationTicks");
            var v = object(root.get("pattern"), "startDistance", "clearance", "minSpawnDistance", "displays",
                    "spiralEvery", "motionEvery", "floorOffset", "ringPoints");
            var s = object(root.get("sound"), "volume", "pitch");
            var start = number(v, "startDistance", .01, 8);
            return new FrostBlizzardProgram(new Pattern(start, number(v, "clearance", .01, 4),
                    number(v, "minSpawnDistance", .01, start), integer(v, "displays", 1, 16),
                    integer(v, "spiralEvery", 1, 20), integer(v, "motionEvery", 1, 20),
                    number(v, "floorOffset", -4, 4), integer(v, "ringPoints", 3, 64)),
                    new Sound((float) number(s, "volume", 0, 2), (float) number(s, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("フロストブリザード宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "damageRatio", .24), positive(params, "radius", 5.25),
                positive(params, "height", 2.5), positive(params, "movementSpeed", .18), positive(params, "orbitVelocity", .16),
                nonnegative(params, "inwardVelocity", .08), nonnegative(params, "verticalVelocity", .04),
                positiveInt(params, "maxTargets", 8), positiveInt(params, "damageIntervalTicks", 10),
                positiveInt(params, "durationTicks", 200), pattern, sound);
    }

    private static double nonnegative(JsonObject params, String key, double fallback) {
        if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value) && value >= 0) return value;
        }
        return fallback;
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

    private static int integer(JsonObject object, String key, int low, int high) throws IOException {
        double count = number(object, key, low, high);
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
        return new IOException("フロストブリザード宣言の項目が不正です: " + field);
    }
}
