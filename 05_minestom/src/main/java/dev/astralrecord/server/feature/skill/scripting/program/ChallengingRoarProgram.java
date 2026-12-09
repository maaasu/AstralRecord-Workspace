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
public final class ChallengingRoarProgram {
    public static final String ID = "swordsman_challenging_roar";
    public static final String HOOK = "compileChallengingRoar";

    private record Parameter(String key, double fallback) {
        public double resolve(JsonObject params) {
            if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double value = raw.getAsDouble();
                if (Double.isFinite(value) && value > 0) return value;
            }
            return fallback;
        }
    }

    public record Values(double radius, double height, int limit, int duration, int visualInterval,
                         int tauntInterval, int hold, double centerOffset, double viewerDistance,
                         float volume, float pitch) {}

    private final Parameter radius, height, limit, duration, visualInterval, tauntInterval, hold;
    private final double centerOffset, viewerDistance;
    private final float volume, pitch;

    private ChallengingRoarProgram(Parameter radius, Parameter height, Parameter limit, Parameter duration,
                                  Parameter visualInterval, Parameter tauntInterval, Parameter hold,
                                  double centerOffset, double viewerDistance, float volume, float pitch) {
        this.radius = radius;
        this.height = height;
        this.limit = limit;
        this.duration = duration;
        this.visualInterval = visualInterval;
        this.tauntInterval = tauntInterval;
        this.hold = hold;
        this.centerOffset = centerOffset;
        this.viewerDistance = viewerDistance;
        this.volume = volume;
        this.pitch = pitch;
    }

    public static ChallengingRoarProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "visuals", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "repeatedAreaTaunt");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var p = object(root.get("parameters"), "radius", "height", "limit", "duration", "visualInterval", "tauntInterval", "hold");
            var visuals = object(root.get("visuals"), "centerOffset", "viewerDistance");
            var sound = object(root.get("sound"), "volume", "pitch");
            return new ChallengingRoarProgram(parameter(p, "radius", "radius", 64), parameter(p, "height", "height", 64),
                    integer(p, "limit", "maxTargets", 128), integer(p, "duration", "durationTicks", 1200),
                    integer(p, "visualInterval", "visualIntervalTicks", 1200), integer(p, "tauntInterval", "tauntIntervalTicks", 1200),
                    integer(p, "hold", "tauntHoldTicks", 1200), number(visuals, "centerOffset", 0, 3),
                    number(visuals, "viewerDistance", 1, 64), (float) number(sound, "volume", 0, 2),
                    (float) number(sound, "pitch", .5, 2));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("チャレンジングロア宣言を読み取れません", bad);
        }
    }

    public Values resolve(JsonObject params) {
        return new Values(radius.resolve(params), height.resolve(params), count(limit, params), count(duration, params),
                count(visualInterval, params), count(tauntInterval, params), count(hold, params),
                centerOffset, viewerDistance, volume, pitch);
    }

    private static int count(Parameter parameter, JsonObject params) {
        double value = parameter.resolve(params);
        return value >= 1 && value <= Integer.MAX_VALUE && value == Math.rint(value)
                ? (int) value : (int) parameter.fallback;
    }

    private static Parameter parameter(JsonObject parent, String field, String key, int upper) throws IOException {
        var value = object(parent.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", 0.000001, upper));
    }

    private static Parameter integer(JsonObject object, String field, String key, int upper) throws IOException {
        var parameter = parameter(object, field, key, upper);
        if (parameter.fallback < 1 || parameter.fallback != Math.rint(parameter.fallback)) throw invalid(field);
        return parameter;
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
        return new IOException("チャレンジングロア宣言の項目が不正です: " + field);
    }
}
