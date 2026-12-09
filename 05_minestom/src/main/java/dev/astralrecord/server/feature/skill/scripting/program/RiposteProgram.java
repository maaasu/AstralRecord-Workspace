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

/** 返し刃とリヴェンジアクセルの共通レシピ。剣気と紋の状態は持たない。 */
public final class RiposteProgram {
    public static final String NORMAL_ID = "swordmaster_riposte";
    public static final String REVENGE_ID = "swordmaster_revenge_accel";
    public static final String HOOK = "compileRiposte";
    public record Sound(float volume, float empoweredPitch, float normalPitch) {}
    public record Finish(double radius, int points) {}
    public record CooldownReset(String first, String second) {}
    public record Plan(double range, double angle, int limit, double damage, double multiplier,
                       Finish finish, Sound sound, CooldownReset reset) {}

    private final String implementationId;
    private final Finish finish;
    private final Sound sound;
    private final CooldownReset reset;

    private RiposteProgram(String implementationId, Finish finish, Sound sound, CooldownReset reset) {
        this.implementationId = implementationId;
        this.finish = finish;
        this.sound = sound;
        this.reset = reset;
    }

    public String implementationId() { return implementationId; }

    public static RiposteProgram parse(String id, String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        if (!NORMAL_ID.equals(id) && !REVENGE_ID.equals(id)) throw invalid("実装ID");
        boolean revenge = REVENGE_ID.equals(id);
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "strike", "cooldown", "finish", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "spendRiposteThenCone");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var strike = object(root.get("strike"), "range", "angle", "limit", "damage", "multiplier");
            symbol(strike, "range", "range");
            symbol(strike, "angle", "angle");
            symbol(strike, "limit", "maxTargets");
            symbol(strike, "damage", "damageRatio");
            symbol(strike, "multiplier", "riposteMultiplier");
            var cooldown = revenge ? object(root.get("cooldown"), "policy", "first", "second")
                    : object(root.get("cooldown"), "policy");
            symbol(cooldown, "policy", revenge ? "onEmpoweredDamage" : "none");
            CooldownReset reset = null;
            if (revenge) {
                symbol(cooldown, "first", "swordmaster_gale_reaper");
                symbol(cooldown, "second", "swordmaster_crimson_drive");
                reset = new CooldownReset(cooldown.get("first").getAsString(), cooldown.get("second").getAsString());
            }
            var f = object(root.get("finish"), "radius", "points");
            var s = object(root.get("sound"), "volume", "empoweredPitch", "normalPitch");
            return new RiposteProgram(id, new Finish(number(f, "radius", .01, 8), points(f)),
                    new Sound((float) number(s, "volume", 0, 2), (float) number(s, "empoweredPitch", .5, 2),
                            (float) number(s, "normalPitch", .5, 2)), reset);
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("返し刃・リヴェンジアクセル宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        boolean revenge = REVENGE_ID.equals(implementationId);
        return new Plan(positive(params, "range", revenge ? 4.5 : 5.5),
                positive(params, "angle", revenge ? 65 : 80), positiveInt(params, "maxTargets", revenge ? 5 : 6),
                positive(params, "damageRatio", revenge ? 2.8 : 4), positive(params, "riposteMultiplier", revenge ? 1.5 : 2),
                finish, sound, reset);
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

    private static int points(JsonObject object) throws IOException {
        double count = number(object, "points", 3, 64);
        if (count != Math.rint(count)) throw invalid("points");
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
        return new IOException("返し刃・リヴェンジアクセル宣言の項目が不正です: " + field);
    }
}
