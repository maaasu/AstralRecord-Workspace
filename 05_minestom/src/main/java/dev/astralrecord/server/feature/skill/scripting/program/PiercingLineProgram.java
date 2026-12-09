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
public final class PiercingLineProgram {
    public static final String ID = "sharpshooter_piercing_line";
    public static final String HOOK = "compilePiercingLine";

    private record Parameter(String key, double fallback) {
        public double resolve(JsonObject params) {
            if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double value = raw.getAsDouble();
                if (Double.isFinite(value) && value > 0) return value;
            }
            return fallback;
        }
    }

    public record Values(double range, double speed, double padding, double damage,
                         double decay, int maxHits) {}
    public record Direct(float volume, float pitch, double impactRadius, int impactPoints,
                         float impactVolume, float pitchStep) {}
    public record Inherited(double advance, double impactRadius, int impactPoints) {}
    /** 通常矢へ引き継いだ後も、受理時点の数値と演出をまとめて保持する。 */
    public record InheritedPlan(Values values, Inherited visual) {
        public InheritedPlan {
            java.util.Objects.requireNonNull(values);
            java.util.Objects.requireNonNull(visual);
        }
    }
    /** 直射本体と継承追撃が一度のスキル発動で共有する、不変の解決済み計画。 */
    public record LaunchPlan(Values directValues, Values inheritedValues, Direct directVisual, Inherited inheritedVisual) {
        public LaunchPlan {
            java.util.Objects.requireNonNull(directValues);
            java.util.Objects.requireNonNull(inheritedValues);
            java.util.Objects.requireNonNull(directVisual);
            java.util.Objects.requireNonNull(inheritedVisual);
        }
        public InheritedPlan inherited() { return new InheritedPlan(inheritedValues, inheritedVisual); }
    }

    private final Parameter range, speed, padding, damage, decay, maxHits;
    private final Direct direct;
    private final Inherited inherited;

    private PiercingLineProgram(Parameter range, Parameter speed, Parameter padding, Parameter damage,
                                Parameter decay, Parameter maxHits, Direct direct, Inherited inherited) {
        this.range = range;
        this.speed = speed;
        this.padding = padding;
        this.damage = damage;
        this.decay = decay;
        this.maxHits = maxHits;
        this.direct = direct;
        this.inherited = inherited;
    }

    public static PiercingLineProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "parameters", "direct", "inherited");
            number(root, "version", 1, 1);
            symbol(root, "operation", "directAndInheritedPiercingLine");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var p = object(root.get("parameters"), "range", "speed", "padding", "damage", "decay", "maxHits");
            var d = object(root.get("direct"), "volume", "pitch", "impactRadius", "impactPoints", "impactVolume", "pitchStep");
            var i = object(root.get("inherited"), "advance", "impactRadius", "impactPoints");
            var max = parameter(p, "maxHits", "maxHits", 6);
            if (max.fallback < 2 || max.fallback != Math.rint(max.fallback)) throw invalid("maxHits");
            return new PiercingLineProgram(parameter(p, "range", "range", 128),
                    parameter(p, "speed", "projectileSpeed", 16),
                    parameter(p, "padding", "projectileHitRadius", 4),
                    parameter(p, "damage", "damageRatio", 100),
                    parameter(p, "decay", "pierceDecay", 1), max,
                    new Direct((float) number(d, "volume", 0, 2), (float) number(d, "pitch", .5, 2),
                            number(d, "impactRadius", .000001, 2), points(d),
                            (float) number(d, "impactVolume", 0, 2), (float) number(d, "pitchStep", 0, .2)),
                    new Inherited(number(i, "advance", 0, 1), number(i, "impactRadius", .000001, 2), points(i)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("ホライゾンブレイカー宣言を読み取れません", bad);
        }
    }

    private Values resolve(JsonObject params, boolean inheritedShot) {
        double hits = maxHits.resolve(params);
        int count = hits <= Integer.MAX_VALUE && hits == Math.rint(hits) ? (int) hits : (int) maxHits.fallback;
        double falloff = decay.resolve(params);
        return new Values(range.resolve(params), speed.resolve(params), padding.resolve(params), damage.resolve(params),
                inheritedShot ? falloff : Math.min(1, falloff), inheritedShot ? count : Math.clamp(count, 2, 6));
    }

    public Values directValues(JsonObject params) { return resolve(params, false); }
    public Values inheritedValues(JsonObject params) { return resolve(params, true); }
    public InheritedPlan inheritedPlan(JsonObject params) { return new InheritedPlan(inheritedValues(params), inherited); }
    public LaunchPlan launchPlan(JsonObject params) {
        return new LaunchPlan(directValues(params), inheritedValues(params), direct, inherited);
    }
    public Direct direct() { return direct; }
    public Inherited inherited() { return inherited; }

    private static Parameter parameter(JsonObject object, String field, String key, double upper) throws IOException {
        var value = object(object.get(field), "key", "fallback");
        symbol(value, "key", key);
        return new Parameter(key, number(value, "fallback", .000001, upper));
    }

    private static int points(JsonObject object) throws IOException {
        var points = number(object, "impactPoints", 3, 32);
        if (points != Math.rint(points)) throw invalid("impactPoints");
        return (int) points;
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
        return new IOException("ホライゾンブレイカー宣言の項目が不正です: " + field);
    }
}
