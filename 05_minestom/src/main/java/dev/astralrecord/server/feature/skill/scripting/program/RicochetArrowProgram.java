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

/** 直射と通常矢の継承を同時に解決し、同じ発動世代に固定する。 */
public final class RicochetArrowProgram {
    public static final String ID = "sharpshooter_ricochet_arrow";
    public static final String HOOK = "compileRicochetArrow";
    public enum Anchor { FEET_PLUS_ONE, BODY_CENTER }
    public enum Visibility { DESTINATION, SPHERE }
    public record Impact(float volume, float pitchStep) {}
    public record Route(int delay, int candidates, Anchor anchor, Visibility visibility, double spacing, Impact impact) {}
    public record Flight(double range, double speed, double padding, float volume, float pitch) {}
    public record Bounce(double ratio, double radius, int count, double decay, Route route) {}
    public record DirectPlan(Flight flight, Bounce bounce) {}
    public record InheritedPlan(Bounce bounce) {}
    public record CastPlan(DirectPlan direct, InheritedPlan inherited) {}

    private final float shotVolume;
    private final float shotPitch;
    private final int maxDirectBounces;
    private final Route directRoute;
    private final Route inheritedRoute;

    private RicochetArrowProgram(float shotVolume, float shotPitch, int maxDirectBounces,
                                 Route directRoute, Route inheritedRoute) {
        this.shotVolume = shotVolume;
        this.shotPitch = shotPitch;
        this.maxDirectBounces = maxDirectBounces;
        this.directRoute = directRoute;
        this.inheritedRoute = inheritedRoute;
    }

    public static RicochetArrowProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "shot", "bounce", "direct", "inherited");
            number(root, "version", 1, 1);
            symbol(root, "operation", "rangedRicochet");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var shot = object(root.get("shot"), "range", "speed", "padding", "volume", "pitch");
            symbol(shot, "range", "range");
            symbol(shot, "speed", "projectileSpeed");
            symbol(shot, "padding", "projectileHitRadius");
            var bounce = object(root.get("bounce"), "damage", "radius", "count", "decay");
            symbol(bounce, "damage", "damageRatio");
            symbol(bounce, "radius", "bounceRadius");
            symbol(bounce, "count", "bounceCount");
            symbol(bounce, "decay", "bounceDecay");
            var direct = object(root.get("direct"), "delay", "candidates", "anchor", "visibility", "maxBounces",
                    "capDecay", "spacing", "impact", "volume", "pitchStep");
            symbol(direct, "anchor", "FEET_PLUS_ONE");
            symbol(direct, "visibility", "DESTINATION");
            symbol(direct, "capDecay", "ONE");
            symbol(direct, "impact", "PARTICLE_AND_SOUND");
            var inherited = object(root.get("inherited"), "delay", "candidates", "anchor", "visibility", "spacing", "impact");
            symbol(inherited, "anchor", "BODY_CENTER");
            symbol(inherited, "visibility", "SPHERE");
            symbol(inherited, "impact", "NONE");
            var directImpact = new Impact((float) number(direct, "volume", 0, 2), (float) number(direct, "pitchStep", 0, 1));
            return new RicochetArrowProgram((float) number(shot, "volume", 0, 2), (float) number(shot, "pitch", .5, 2),
                    integer(direct, "maxBounces", 1, 4),
                    new Route(integer(direct, "delay", 1, 80), integer(direct, "candidates", 1, 64),
                            Anchor.FEET_PLUS_ONE, Visibility.DESTINATION, number(direct, "spacing", .05, 2), directImpact),
                    new Route(integer(inherited, "delay", 1, 80), integer(inherited, "candidates", 1, 64),
                            Anchor.BODY_CENTER, Visibility.SPHERE, number(inherited, "spacing", .05, 2), null));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("リフレインアロー宣言を読み取れません", bad);
        }
    }

    public CastPlan resolve(JsonObject params) {
        var flight = new Flight(positive(params, "range", 19), positive(params, "projectileSpeed", 1.8),
                positive(params, "projectileHitRadius", .6), shotVolume, shotPitch);
        double ratio = positive(params, "damageRatio", 1.2);
        double radius = positive(params, "bounceRadius", 5);
        int count = positiveInt(params, "bounceCount", 2);
        double decay = positive(params, "bounceDecay", .7);
        var direct = new Bounce(ratio,radius,Math.min(maxDirectBounces,count),Math.min(1,decay),directRoute);
        var inherited = new Bounce(ratio,radius,count,decay,inheritedRoute);
        return new CastPlan(new DirectPlan(flight,direct),new InheritedPlan(inherited));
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
        return new IOException("リフレインアロー宣言の項目が不正です: " + field);
    }
}
