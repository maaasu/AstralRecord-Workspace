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
public final class FadeShotProgram {
    public static final String ID = "hunter_fade_shot";
    public static final String HOOK = "compileFadeShot";

    private record Parameter(String key, double fallback) {
        public double resolve(JsonObject params) {
            if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double value = raw.getAsDouble();
                if (Double.isFinite(value) && value > 0) return value;
            }
            return fallback;
        }
    }

    public record Values(double range, double speed, double padding, double damage, double spread,
                         int pellets, double backstep, double eyeOffset, double spacing, float volume, float pitch) {}

    private record Fan(double maxSpread, int minPellets, int maxPellets) {
        public boolean validPelletCount(double count) {
            return count >= minPellets && count <= maxPellets && count == Math.rint(count) && ((int) count & 1) != 0;
        }
    }
    private record Trail(double eyeOffset, double spacing) {}
    private record Sound(float volume, float pitch) {}

    private final Parameter range, speed, padding, damage, spread, pellets, backstep;
    private final Fan fan;
    private final Trail trail;
    private final Sound sound;

    private FadeShotProgram(Parameter range, Parameter speed, Parameter padding, Parameter damage,
                            Parameter spread, Parameter pellets, Parameter backstep, Fan fan, Trail trail, Sound sound) {
        this.range = range;
        this.speed = speed;
        this.padding = padding;
        this.damage = damage;
        this.spread = spread;
        this.pellets = pellets;
        this.backstep = backstep;
        this.fan = fan;
        this.trail = trail;
        this.sound = sound;
    }

    public static FadeShotProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "fan", "trail", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "fanThenBackstep");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var p = object(root.get("parameters"), "range", "speed", "padding", "damage", "spread", "pellets", "backstep");
            var f = object(root.get("fan"), "maxSpread", "minPellets", "maxPellets");
            var t = object(root.get("trail"), "eyeOffset", "spacing");
            var s = object(root.get("sound"), "volume", "pitch");
            var fan = new Fan(number(f, "maxSpread", 1, 90), odd(f, "minPellets", 3), odd(f, "maxPellets", 3));
            var pellets = parameter(p, "pellets", "pelletCount", 9);
            if (!fan.validPelletCount(pellets.fallback)) throw invalid("pelletCount");
            return new FadeShotProgram(parameter(p, "range", "range", 128),
                    parameter(p, "speed", "projectileSpeed", 16), parameter(p, "padding", "projectileHitRadius", 4),
                    parameter(p, "damage", "damageRatio", 100), parameter(p, "spread", "spreadAngle", 90),
                    pellets, parameter(p, "backstep", "backstepVelocity", 8), fan,
                    new Trail(number(t, "eyeOffset", 0, 3), number(t, "spacing", .1, 2)),
                    new Sound((float) number(s, "volume", 0, 2), (float) number(s, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("フェイドショット宣言を読み取れません", bad);
        }
    }

    public Values resolve(JsonObject params) {
        double count = pellets.resolve(params);
        return new Values(range.resolve(params), speed.resolve(params), padding.resolve(params), damage.resolve(params),
                Math.min(fan.maxSpread, spread.resolve(params)), fan.validPelletCount(count) ? (int) count : (int) pellets.fallback,
                backstep.resolve(params), trail.eyeOffset, trail.spacing, sound.volume, sound.pitch);
    }

    private static int odd(JsonObject object, String key, int low) throws IOException {
        double n = number(object, key, low, 9);
        if (n != Math.rint(n) || ((int) n & 1) == 0) throw invalid(key);
        return (int) n;
    }

    private static Parameter parameter(JsonObject object, String field, String key, double upper) throws IOException {
        var value = object(object.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", .000001, upper));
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
        return new IOException("フェイドショット宣言の項目が不正です: " + field);
    }
}
