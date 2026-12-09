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

/** 回復と剣気補充の宣言。剣気の所有・判断はJavaの共有状態だけが担う。 */
public final class SereneMendProgram {
    public static final String ID = "swordmaster_serene_mend";
    public static final String HOOK = "compileSereneMend";
    public record Rings(double centerHeight, int frames, int interval, double heightStep,
                        double baseRadius, double radiusStep, int points) {}
    public record Sound(float volume, float reinforcedPitch, float normalPitch) {}
    public record Plan(double health, double bonusHealth, double energy, boolean gain, Rings rings, Sound sound) {}

    private final Rings rings;
    private final Sound sound;

    private SereneMendProgram(Rings rings, Sound sound) {
        this.rings = rings;
        this.sound = sound;
    }

    public static SereneMendProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "recovery", "rings", "sound");
            number(root, "version", 1, 1);
            symbol(root, "operation", "healAndPrepareRiposte");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var recovery = object(root.get("recovery"), "health", "bonusHealth", "energy", "gain");
            symbol(recovery, "health", "healHpRatio");
            symbol(recovery, "bonusHealth", "riposteHealHpRatio");
            symbol(recovery, "energy", "energyRecovery");
            symbol(recovery, "gain", "riposteGain");
            var r = object(root.get("rings"), "centerHeight", "frames", "interval", "heightStep",
                    "baseRadius", "radiusStep", "points");
            var s = object(root.get("sound"), "volume", "reinforcedPitch", "normalPitch");
            var rings = new Rings(number(r, "centerHeight", 0, 3), integer(r, "frames", 1, 8),
                    integer(r, "interval", 1, 20), number(r, "heightStep", 0, 2), number(r, "baseRadius", .01, 8),
                    number(r, "radiusStep", 0, 2), integer(r, "points", 3, 64));
            if (rings.baseRadius() - (rings.frames() - 1) * rings.radiusStep() <= 0) throw invalid("radiusStep");
            return new SereneMendProgram(rings, new Sound((float) number(s, "volume", 0, 2),
                    (float) number(s, "reinforcedPitch", .5, 2), (float) number(s, "normalPitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("明鏡止水宣言を読み取れません", bad);
        }
    }

    public Plan resolve(JsonObject params) {
        // マスターの正常値を使い、欠損入力だけ従来のMinestomと同じ既定値に戻す。
        return new Plan(positive(params, "healHpRatio", .12), positive(params, "riposteHealHpRatio", .10),
                positive(params, "energyRecovery", 15), positive(params, "riposteGain", 1) > 0, rings, sound);
    }

    private static double positive(JsonObject params, String key, double fallback) {
        if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value) && value > 0) return value;
        }
        return fallback;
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
        return new IOException("明鏡止水宣言の項目が不正です: " + field);
    }
}
