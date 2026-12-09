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
public final class CrashArrowProgram {
    public static final String ID = "hunter_crash_arrow";
    public static final String HOOK = "compileCrashArrow";

    private record Parameter(String key, double fallback, boolean zeroAllowed) {
        public double resolve(JsonObject params) {
            if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double value = raw.getAsDouble();
                if (Double.isFinite(value) && (zeroAllowed ? value >= 0 : value > 0)) return value;
            }
            return fallback;
        }
    }

    public record Values(double range, double speed, double padding, double damage,
                         double shield, double superCritical) {}
    public record Launch(float volume, float pitch) {}

    private final Parameter range, speed, padding, damage, shield, superCritical;
    private final Launch launch;

    private CrashArrowProgram(Parameter range, Parameter speed, Parameter padding, Parameter damage,
                              Parameter shield, Parameter superCritical, Launch launch) {
        this.range = range;
        this.speed = speed;
        this.padding = padding;
        this.damage = damage;
        this.shield = shield;
        this.superCritical = superCritical;
        this.launch = launch;
    }

    public static CrashArrowProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "launch");
            number(root, "version", 1, 1);
            symbol(root, "operation", "straightRangedShieldBreak");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var p = object(root.get("parameters"), "range", "speed", "padding", "damage", "shield", "superCritical");
            var launch = object(root.get("launch"), "volume", "pitch");
            return new CrashArrowProgram(parameter(p, "range", "range", 128, false),
                    parameter(p, "speed", "projectileSpeed", 16, false),
                    parameter(p, "padding", "projectileHitRadius", 4, false),
                    parameter(p, "damage", "damageRatio", 100, false),
                    parameter(p, "shield", "shieldBreakMultiplier", 100, false),
                    parameter(p, "superCritical", "superStarCriticalChance", 100, true),
                    new Launch((float) number(launch, "volume", 0, 2), (float) number(launch, "pitch", .5, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("クラッシュアロー宣言を読み取れません", bad);
        }
    }

    public Values resolve(JsonObject params) {
        return new Values(range.resolve(params), speed.resolve(params), padding.resolve(params), damage.resolve(params),
                shield.resolve(params), superCritical.resolve(params));
    }

    public Launch launch() { return launch; }

    private static Parameter parameter(JsonObject object, String field, String key, double upper,
                                       boolean zeroAllowed) throws IOException {
        var value = object(object.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", zeroAllowed ? 0 : .000001, upper), zeroAllowed);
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
        return new IOException("クラッシュアロー宣言の項目が不正です: " + field);
    }
}
