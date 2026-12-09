package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 状態異常成立で開く、一人分のMP回復陣の不変ポリシー。 */
public final class PrismConditionProgram {
    public static final String ID = "wizard_prism_condition";

    private static final Set<String> TEXT_FIELDS = Set.of("trigger", "targetPolicy", "radiusParameter",
            "durationParameter", "recoveryParameter");
    private static final Set<String> NUMBER_FIELDS = Set.of("version", "centerY", "height", "ringEvery",
            "ringPoints", "sparkleY", "openVolume", "openPitch", "recoverVolume", "recoverPitch");

    public record Published(MasterData.Snapshot master, String generation, PrismConditionProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Empty Prism generation");
            Objects.requireNonNull(program);
        }

        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public record Visual(double centerY, double height, int ringEvery, int ringPoints, double sparkleY,
                         float openVolume, float openPitch, float recoverVolume, float recoverPitch) {}

    public record Plan(double radius, int duration, double recoveryRatio, Visual visual) {}

    private final String radiusKey, durationKey, recoveryKey;
    private final Visual visual;

    private PrismConditionProgram(Map<String, String> values) {
        if (integer(values, "version", 1, 1) != 1
                || !"conditionApplied".equals(values.get("trigger"))
                || !"firstEffectiveByUuid".equals(values.get("targetPolicy")))
            throw new IllegalArgumentException("Unsupported Prism recovery policy");
        radiusKey = reference(values, "radiusParameter");
        durationKey = reference(values, "durationParameter");
        recoveryKey = reference(values, "recoveryParameter");
        Set.of(radiusKey, durationKey, recoveryKey); // 同じマスター値を異なる意味に流用しない。
        visual = new Visual(number(values, "centerY", -2, 2), number(values, "height", 0, 32),
                integer(values, "ringEvery", 1, 200), integer(values, "ringPoints", 1, 128),
                number(values, "sparkleY", -2, 4),
                (float) number(values, "openVolume", 0, 4), (float) number(values, "openPitch", .01, 4),
                (float) number(values, "recoverVolume", 0, 4), (float) number(values, "recoverPitch", .01, 4));
    }

    private static String reference(Map<String, String> values, String key) {
        var value = values.get(key);
        if (!value.matches("[a-z][a-zA-Z0-9]{0,63}")) throw new IllegalArgumentException(key);
        return value;
    }

    private static double number(Map<String, String> values, String key, double min, double max) {
        var parsed = new BigDecimal(values.get(key)).doubleValue();
        if (!Double.isFinite(parsed) || parsed < min || parsed > max) throw new IllegalArgumentException(key);
        return parsed;
    }

    private static int integer(Map<String, String> values, String key, int min, int max) {
        var parsed = new BigDecimal(values.get(key)).intValueExact();
        if (parsed < min || parsed > max) throw new IllegalArgumentException(key);
        return parsed;
    }

    public static PrismConditionProgram parse(String json) throws IOException {
        if (json == null || json.length() > 2048) throw new IOException("プリズムコンディション宣言が長すぎます");
        var values = new HashMap<String, String>();
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                var key = reader.nextName();
                var expected = TEXT_FIELDS.contains(key) ? JsonToken.STRING
                        : NUMBER_FIELDS.contains(key) ? JsonToken.NUMBER : null;
                if (expected == null || values.containsKey(key) || reader.peek() != expected)
                    throw new IOException("プリズムコンディション宣言の項目が不正です: " + key);
                values.put(key, reader.nextString());
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || values.size() != TEXT_FIELDS.size() + NUMBER_FIELDS.size())
                throw new IOException("プリズムコンディション宣言の項目に過不足があります");
            return new PrismConditionProgram(values);
        } catch (IllegalStateException | IllegalArgumentException | ArithmeticException malformed) {
            throw new IOException("プリズムコンディション宣言を読み取れません", malformed);
        }
    }

    public Plan resolve(JsonObject resolvedMaster) {
        // RESTの解決済み値が正本。旧Minestomの未指定・非数値互換だけここに維持する。
        return new Plan(positive(resolvedMaster, radiusKey, 1),
                (int) positive(resolvedMaster, durationKey, 60),
                positive(resolvedMaster, recoveryKey, .03), visual);
    }

    private static double positive(JsonObject params, String key, double fallback) {
        var element = params.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return fallback;
        double value = element.getAsDouble();
        return Double.isFinite(value) && value > 0 ? value : fallback;
    }
}
