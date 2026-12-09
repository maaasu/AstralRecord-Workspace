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

/** 通常版とαで共用する検証済みの投射／回復レシピ。マスターの値は発動時に解決する。 */
public final class HealArrowProgram {
    public static final String NORMAL_ID = "hunter_heal_arrow";
    public static final String ALPHA_ID = "archer_heal_arrow_alpha";
    public static final String HOOK = "compileHealArrow";

    public enum Healing { FLAT, PERCENT_MAX_HEALTH }

    public record Sound(float volume, float pitch) {}
    public record Flight(double speed, double padding, double damage, double gravity, int ticks, double range) {}
    public record Area(double radius, int duration, Healing healing, double amount, int ringInterval, int ringPoints) {}
    public record CastPlan(Flight flight, Area area, Sound launch, Sound landing, int receivedBuffTicks) {}

    private final String implementationId;
    private final Healing healing;
    private final String parameter;
    private final int receivedBuffTicks, flightTicks, ringInterval, ringPoints;
    private final double gravity, range;
    private final Sound launch, landing;

    private HealArrowProgram(String implementationId, Healing healing, String parameter, int receivedBuffTicks,
                             double gravity, int flightTicks, double range, int ringInterval, int ringPoints,
                             Sound launch, Sound landing) {
        this.implementationId = implementationId;
        this.healing = healing;
        this.parameter = parameter;
        this.receivedBuffTicks = receivedBuffTicks;
        this.gravity = gravity;
        this.flightTicks = flightTicks;
        this.range = range;
        this.ringInterval = ringInterval;
        this.ringPoints = ringPoints;
        this.launch = launch;
        this.landing = landing;
    }

    public String implementationId() { return implementationId; }

    public static HealArrowProgram parse(String implementationId, String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        if (!NORMAL_ID.equals(implementationId) && !ALPHA_ID.equals(implementationId)) throw invalid("実装ID");
        boolean alpha = ALPHA_ID.equals(implementationId);
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "healing", "flight", "area", "launch", "landing");
            number(root, "version", 1, 1);
            symbol(root, "operation", "piercingHealingArrow");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var h = object(root.get("healing"), "mode", "parameter", "receivedBuffTicks");
            symbol(h, "mode", alpha ? "percentMaxHealth" : "flat");
            var parameter = alpha ? "healPercent" : "healAmount";
            symbol(h, "parameter", parameter);
            var f = object(root.get("flight"), "gravity", "ticks", "range");
            var a = object(root.get("area"), "ringInterval", "ringPoints");
            return new HealArrowProgram(implementationId, alpha ? Healing.PERCENT_MAX_HEALTH : Healing.FLAT, parameter,
                    integer(h, "receivedBuffTicks", 0, alpha ? 1200 : 0), number(f, "gravity", 0, 1),
                    integer(f, "ticks", 1, 160), number(f, "range", .000001, 128), integer(a, "ringInterval", 1, 60),
                    integer(a, "ringPoints", 3, 64), sound(root.get("launch")), sound(root.get("landing")));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("ヒールアロー宣言を読み取れません", bad);
        }
    }

    public CastPlan resolve(JsonObject params) {
        // 以前のMinestomの欠損入力との互換値。設定されたREST値を上書きしない。
        double amount = positive(params, parameter, healing == Healing.FLAT ? 45 : 3.5);
        double duration = positive(params, "areaDurationTicks", 60);
        int ticks = duration >= 1 && duration <= Integer.MAX_VALUE && duration == Math.rint(duration) ? (int) duration : 60;
        var flight = new Flight(positive(params, "projectileSpeed", 1.25), positive(params, "projectileHitRadius", .45),
                positive(params, "damageRatio", .36), gravity, flightTicks, range);
        var area = new Area(positive(params, "radius", 2), ticks, healing, amount, ringInterval, ringPoints);
        return new CastPlan(flight, area, launch, landing, receivedBuffTicks);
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

    private static Sound sound(JsonElement raw) throws IOException {
        var sound = object(raw, "volume", "pitch");
        return new Sound((float) number(sound, "volume", 0, 2), (float) number(sound, "pitch", .5, 2));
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
        return new IOException("ヒールアロー宣言の項目が不正です: " + field);
    }
}
