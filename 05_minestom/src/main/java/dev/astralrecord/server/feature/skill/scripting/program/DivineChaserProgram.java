package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;

/** 既存の聖技命中から予約する、防御力参照の追尾追撃レシピ。 */
public final class DivineChaserProgram {
    public static final String ID = "paladin_divine_chaser";
    public static final String HOOK = "compileDivineChaser";
    public record Published(MasterData.Snapshot master, String generation, DivineChaserProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Blank chaser script generation");
            Objects.requireNonNull(program);
        }

        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public record Flight(double aboveEye, double minimumRange, double trailSpacing) {}
    public record Plan(int delay, double manaCost, double ratio, double sphereRadius, int spherePoints,
                       double speed, double padding, Flight flight) {}

    private final int delay;
    private final Flight flight;

    private DivineChaserProgram(int delay, Flight flight) {
        this.delay = delay;
        this.flight = flight;
    }

    public static DivineChaserProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(read(reader, 0), "version", "operation", "trigger", "parameters", "flight");
            number(root, "version", 1, 1);
            symbol(root, "operation", "holyHitHomingChaser");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("末尾");
            var trigger = object(root.get("trigger"), "delayTicks", "resource", "attackPower");
            symbol(trigger, "resource", "BOUND_MANA");
            symbol(trigger, "attackPower", "PALADIN_DEFENSE_STRENGTH");
            var params = object(root.get("parameters"), "ratio", "sphereRadius", "points", "speed", "padding");
            symbol(params, "ratio", "damageRatio");
            symbol(params, "sphereRadius", "sphereRadius");
            symbol(params, "points", "spherePoints");
            symbol(params, "speed", "projectileSpeed");
            symbol(params, "padding", "projectileHitRadius");
            var flight = object(root.get("flight"), "aboveEye", "minimumRange", "trailSpacing");
            return new DivineChaserProgram(integer(trigger, "delayTicks", 1, 40),
                    new Flight(number(flight, "aboveEye", 0, 6), number(flight, "minimumRange", .01, 4),
                            number(flight, "trailSpacing", .05, 2)));
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("ディバインチェイサー宣言を読み取れません", bad);
        }
    }

    public Plan resolve(Resolved passive) {
        var p = passive.params();
        return new Plan(delay, passive.costs().getOrDefault(Resource.MANA, 2d),
                Math.max(0, value(p, "damageRatio", .20)), value(p, "sphereRadius", .8),
                Math.clamp((int) value(p, "spherePoints", 32), 1, 256),
                Math.max(.05, value(p, "projectileSpeed", 1.25)), Math.max(0, value(p, "projectileHitRadius", .35)), flight);
    }

    private static double value(JsonObject params, String key, double fallback) {
        if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value)) return value;
        }
        return fallback;
    }

    private static int integer(JsonObject object, String key, int lower, int upper) throws IOException {
        double value = number(object, key, lower, upper);
        if (value != Math.rint(value)) throw invalid(key);
        return (int) value;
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
        return new IOException("ディバインチェイサー宣言の項目が不正です: " + field);
    }
}
