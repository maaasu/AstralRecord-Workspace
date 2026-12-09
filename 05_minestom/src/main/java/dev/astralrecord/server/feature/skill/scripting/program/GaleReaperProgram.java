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

/** 安全な突進の終点・無属性近接・直接討伐だけのCD短縮を使う宣言。 */
public final class GaleReaperProgram {
    public static final String ID = "swordmaster_gale_reaper";
    public static final String HOOK = "compileGaleReaper";
    public record Track(double height, double spacing) {}
    public record Slash(double radius, double halfAngle, int segments, int bands, double bandHeight) {}
    public record Finish(int cooldownTicks, double ringRadius, int ringPoints) {}
    public record Sound(float arrivalVolume, float arrivalPitch, float slashVolume, float slashPitch,
                        float killVolume, float killPitch) {}
    public record Plan(double range, double padding, int limit, double damage,
                       Track track, Slash slash, Finish finish, Sound sound) {}

    private final Track track;
    private final Slash slash;
    private final Finish finish;
    private final Sound sound;

    private GaleReaperProgram(Track track, Slash slash, Finish finish, Sound sound) {
        this.track = track;
        this.slash = slash;
        this.finish = finish;
        this.sound = sound;
    }

    public static GaleReaperProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "strike", "track", "slash", "finish", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "safeDashWithNeutralLineAndDirectKillReceipt");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var strike = object(root.get("strike"), "range", "padding", "limit", "damage");
            symbol(strike, "range", "range");
            symbol(strike, "padding", "hitRadius");
            symbol(strike, "limit", "maxTargets");
            symbol(strike, "damage", "damageRatio");
            var track = object(root.get("track"), "height", "spacing");
            var slash = object(root.get("slash"), "radius", "halfAngle", "segments", "bands", "bandHeight");
            var finish = object(root.get("finish"), "policy", "cooldownTicks", "ringRadius", "ringPoints");
            symbol(finish, "policy", "directKill");
            var sound = object(root.get("sound"), "arrivalVolume", "arrivalPitch", "slashVolume", "slashPitch",
                    "killVolume", "killPitch");
            return new GaleReaperProgram(new Track(number(track, "height", 0, 3), number(track, "spacing", .05, 2)),
                    new Slash(number(slash, "radius", .01, 8), number(slash, "halfAngle", .01, 180),
                            integer(slash, "segments", 1, 64), integer(slash, "bands", 1, 4),
                            number(slash, "bandHeight", 0, 2)),
                    new Finish(integer(finish, "cooldownTicks", 1, 1), number(finish, "ringRadius", .01, 8),
                            integer(finish, "ringPoints", 3, 64)),
                    new Sound((float) number(sound, "arrivalVolume", 0, 2), (float) number(sound, "arrivalPitch", .5, 2),
                            (float) number(sound, "slashVolume", 0, 2), (float) number(sound, "slashPitch", .5, 2),
                            (float) number(sound, "killVolume", 0, 2), (float) number(sound, "killPitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("疾風抜刀宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        return new Plan(positive(params, "range", 7), positive(params, "hitRadius", 1.25),
                positiveInt(params, "maxTargets", 6), positive(params, "damageRatio", 3.4), track, slash, finish, sound);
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
        return new IOException("疾風抜刀宣言の項目が不正です: " + field);
    }
}
