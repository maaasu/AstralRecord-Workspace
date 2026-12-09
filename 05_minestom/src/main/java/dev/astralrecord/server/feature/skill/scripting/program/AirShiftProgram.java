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

/** ゲストが公開時に提供する空中シフトの不変計画。毎tickのゲスト呼び出しは行わない。 */
public final class AirShiftProgram {
    public static final String ID = "archer_air_shift";
    private static final Set<String> TEXT = Set.of("direction", "reuse", "horizontalParameter", "verticalParameter",
            "soundParameter", "volumeParameter", "pitchParameter", "firstSound", "deniedSound");
    private static final Set<String> NUMBER = Set.of("version", "firstVolume", "firstPitch", "deniedVolume",
            "deniedPitch", "lineSpacing");

    public record Published(MasterData.Snapshot master, String generation, AirShiftProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Empty Air Shift generation");
            Objects.requireNonNull(program);
        }

        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public record Sound(String key, float volume, float pitch) {}
    public record Plan(double horizontal, double vertical, Sound trigger, Sound denied, double lineSpacing) {}

    private final String horizontal, vertical, sound, volume, pitch;
    private final Sound triggerDefault, denied;
    private final double spacing;

    private AirShiftProgram(Map<String, String> fields) {
        if (new BigDecimal(fields.get("version")).intValueExact() != 1
                || !"inputOrBackwards".equals(fields.get("direction"))
                || !"untilLanding".equals(fields.get("reuse")))
            throw new IllegalArgumentException("Unknown Air Shift policy");
        horizontal = parameter(fields, "horizontalParameter");
        vertical = parameter(fields, "verticalParameter");
        sound = parameter(fields, "soundParameter");
        volume = parameter(fields, "volumeParameter");
        pitch = parameter(fields, "pitchParameter");
        Set.of(horizontal, vertical, sound, volume, pitch); // 重複参照は禁止。
        String firstSound = fields.get("firstSound");
        String deniedSound = fields.get("deniedSound");
        if (!soundKey(firstSound) || !soundKey(deniedSound)) throw new IllegalArgumentException("Invalid Air Shift sound");
        triggerDefault = new Sound(firstSound, (float) number(fields, "firstVolume", 0, 4),
                (float) number(fields, "firstPitch", .01, 4));
        denied = new Sound(deniedSound, (float) number(fields, "deniedVolume", 0, 4),
                (float) number(fields, "deniedPitch", .01, 4));
        spacing = number(fields, "lineSpacing", .05, 4);
    }

    private static boolean soundKey(String key) {
        return key.length() <= 96 && key.matches("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    }

    private static String parameter(Map<String, String> fields, String key) {
        String value = fields.get(key);
        if (!value.matches("[a-z][a-zA-Z0-9]{0,63}")) throw new IllegalArgumentException(key);
        return value;
    }

    private static double number(Map<String, String> values, String key, double min, double max) {
        double parsed = new BigDecimal(values.get(key)).doubleValue();
        if (!Double.isFinite(parsed) || parsed < min || parsed > max) throw new IllegalArgumentException(key);
        return parsed;
    }

    public static AirShiftProgram parse(String json) throws IOException {
        if (json == null || json.length() > 2048) throw new IOException("エアーシフト宣言が長すぎます");
        var fields = new HashMap<String, String>();
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                var key = reader.nextName();
                var type = TEXT.contains(key) ? JsonToken.STRING : NUMBER.contains(key) ? JsonToken.NUMBER : null;
                if (type == null || fields.containsKey(key) || reader.peek() != type)
                    throw new IOException("エアーシフト宣言の項目が不正です: " + key);
                fields.put(key, reader.nextString());
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != TEXT.size() + NUMBER.size())
                throw new IOException("エアーシフト宣言の項目に過不足があります");
            return new AirShiftProgram(fields);
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException malformed) {
            throw new IOException("エアーシフト宣言を読み取れません", malformed);
        }
    }

    public Plan resolve(JsonObject params) {
        var value = params.get(sound);
        String name = value instanceof com.google.gson.JsonPrimitive primitive && primitive.isString()
                ? primitive.getAsString() : triggerDefault.key();
        if (!soundKey(name)) name = triggerDefault.key();
        var trigger = new Sound(name,
                (float) field(params, volume, triggerDefault.volume(), 0, 4),
                (float) field(params, pitch, triggerDefault.pitch(), .01, 4));
        // 旧Minestomの未指定値互換。通常の速度指定はRESTの解決済みマスターが正本。異常な速度値は安全域に丸めず既定値へ戻す。
        return new Plan(field(params, horizontal, 1.45, -8, 8),
                field(params, vertical, .25, -8, 8), trigger, denied, spacing);
    }

    private static double field(JsonObject params, String key, double fallback, double min, double max) {
        var value = params.get(key);
        if (!(value instanceof com.google.gson.JsonPrimitive number) || !number.isNumber()) return fallback;
        double parsed = number.getAsDouble();
        return Double.isFinite(parsed) && parsed >= min && parsed <= max ? parsed : fallback;
    }
}
