package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 公開までに検査する不変の宣言。時計・プレイヤー・ゲストの実行環境を保持しない。 */
public final class MeditationProgram {
    public static final String ID = "adventurer_meditation";
    private static final Map<String, JsonToken> FIELDS = Map.of(
            "schemaVersion", JsonToken.NUMBER,
            "chargeTicks", JsonToken.STRING, "durationTicks", JsonToken.STRING,
            "initialMultiplier", JsonToken.STRING, "multiplierIncrement", JsonToken.STRING,
            "stepTicks", JsonToken.NUMBER, "movementBonus", JsonToken.NUMBER,
            "refillMana", JsonToken.BOOLEAN, "refillEnergy", JsonToken.BOOLEAN);

    public record Published(MasterData.Snapshot master, String generation, MeditationProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Empty Meditation generation");
            Objects.requireNonNull(program);
        }

        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    /** 個々の集中を開始するときに解決し、当該集中が終わるまで固定する。 */
    public record Plan(long chargeTicks, long durationTicks, double initialMultiplier, double multiplierIncrement,
                       int stepTicks, double movementBonus, boolean refillMana, boolean refillEnergy) {
        public double multiplier(long activeTicks) {
            return initialMultiplier + activeTicks / stepTicks * multiplierIncrement;
        }
    }

    private final String charge, duration, initial, increment;
    private final int stepTicks;
    private final double movementBonus;
    private final boolean refillMana, refillEnergy;

    private MeditationProgram(Map<String, Object> values) {
        charge = parameter(values, "chargeTicks");
        duration = parameter(values, "durationTicks");
        initial = parameter(values, "initialMultiplier");
        increment = parameter(values, "multiplierIncrement");
        if (java.util.Set.of(charge, duration, initial, increment).size() != 4)
            throw new IllegalArgumentException("Duplicate Meditation master parameter");
        stepTicks = new java.math.BigDecimal((String) values.get("stepTicks")).intValueExact();
        movementBonus = Double.parseDouble((String) values.get("movementBonus"));
        if (stepTicks < 1 || stepTicks > 72000 || !Double.isFinite(movementBonus)
                || movementBonus < 0 || movementBonus > 10)
            throw new IllegalArgumentException("Invalid Meditation cadence or movement modifier");
        if (new java.math.BigDecimal((String) values.get("schemaVersion")).compareTo(java.math.BigDecimal.ONE) != 0)
            throw new IllegalArgumentException("Unsupported Meditation schema");
        refillMana = (boolean) values.get("refillMana");
        refillEnergy = (boolean) values.get("refillEnergy");
    }

    private static String parameter(Map<String, Object> values, String key) {
        String value = (String) values.get(key);
        if (!value.matches("[a-z][a-zA-Z0-9]{0,63}"))
            throw new IllegalArgumentException("Invalid Meditation master parameter: " + key);
        return value;
    }

    public static MeditationProgram parse(String json) throws IOException {
        if (json == null || json.length() > 1024) throw new IOException("メディテーション宣言が長すぎます");
        var values = new HashMap<String, Object>();
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                var token = FIELDS.get(key);
                if (token == null || values.containsKey(key) || reader.peek() != token)
                    throw new IOException("メディテーション宣言の項目が不正です: " + key);
                values.put(key, token == JsonToken.BOOLEAN ? reader.nextBoolean() : reader.nextString());
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || values.size() != FIELDS.size())
                throw new IOException("メディテーション宣言の項目に過不足があります");
            return new MeditationProgram(values);
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException malformed) {
            throw new IOException("メディテーション宣言を読み取れません", malformed);
        }
    }

    public Plan resolve(JsonObject params) {
        // 既存 Minestom の未指定値の互換。通常は REST 由来の解決済み数値を使用する。
        return new Plan((long) number(params, charge, 60), (long) number(params, duration, 140),
                number(params, initial, 2), number(params, increment, .5),
                stepTicks, movementBonus, refillMana, refillEnergy);
    }

    private static double number(JsonObject params, String key, double fallback) {
        return params.get(key) instanceof com.google.gson.JsonPrimitive value ? value.getAsDouble() : fallback;
    }
}
