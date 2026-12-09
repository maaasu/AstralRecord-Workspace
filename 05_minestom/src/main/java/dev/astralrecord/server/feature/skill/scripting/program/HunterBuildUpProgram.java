package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashSet;

/** ビルドアップの事前検証済み命令。ゲスト・キャラクター・保留タスクを保持しない。 */
public final class HunterBuildUpProgram {
    private record Parameter(String key, double fallback) {
        private double resolve(JsonObject params) {
            if (params.get(key) instanceof JsonPrimitive raw && raw.isNumber()) {
                double number = raw.getAsDouble();
                if (Double.isFinite(number) && number > 0) return number;
            }
            return fallback;
        }
        private int exactInt(JsonObject params) {
            double number = resolve(params);
            return number <= Integer.MAX_VALUE && number == Math.rint(number) ? (int) number : (int) fallback;
        }
    }

    public record Resolved(int duration, double rangedRatio, double energyRatio, int pulseInterval) {}

    private final Parameter duration, rangedRatio, energyRatio;
    private final int pulseInterval;

    private HunterBuildUpProgram(Parameter duration, Parameter rangedRatio, Parameter energyRatio, int pulseInterval) {
        this.duration = duration;
        this.rangedRatio = rangedRatio;
        this.energyRatio = energyRatio;
        this.pulseInterval = pulseInterval;
    }

    public static HunterBuildUpProgram parse(String input) throws IOException {
        if (input == null || input.length() > 2048) throw invalid();
        Parameter duration = null, attack = null, energy = null;
        int interval = 0;
        var fields = new HashSet<String>();
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String field = reader.nextName();
                if (!fields.add(field)) throw invalid();
                switch (field) {
                    case "version" -> {
                        if (number(reader).intValueExact() != 1) throw invalid();
                    }
                    case "operation" -> symbol(reader, "timedRangedPowerWithEnergyRecovery");
                    case "duration" -> duration = parameter(reader, "buffDurationTicks", 72_000, true);
                    case "rangedRatio" -> attack = parameter(reader, "rangedAttackIncreaseRatio", 10, false);
                    case "energyRatio" -> energy = parameter(reader, "energyRecoveryRatio", 1, false);
                    case "pulseInterval" -> {
                        interval = number(reader).intValueExact();
                        if (interval < 1 || interval > 1200) throw invalid();
                    }
                    case "energyBase" -> symbol(reader, "castSnapshotMaximum");
                    case "stacking" -> symbol(reader, "replace");
                    case "shotConsumption" -> symbol(reader, "none");
                    default -> throw invalid();
                }
            }
            reader.endObject();
            if (fields.size() != 9 || reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
            return new HunterBuildUpProgram(duration, attack, energy, interval);
        } catch (IllegalStateException | IllegalArgumentException | ArithmeticException malformed) {
            throw new IOException("ビルドアップ宣言を読み取れません", malformed);
        }
    }

    private static Parameter parameter(JsonReader reader, String key, int maximum, boolean integer) throws IOException {
        String actual = null;
        BigDecimal fallback = null;
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "key" -> {
                    if (actual != null || reader.peek() != JsonToken.STRING) throw invalid();
                    actual = reader.nextString();
                }
                case "fallback" -> {
                    if (fallback != null) throw invalid();
                    fallback = number(reader);
                }
                default -> throw invalid();
            }
        }
        reader.endObject();
        if (!key.equals(actual) || fallback == null || fallback.signum() <= 0
                || fallback.compareTo(BigDecimal.valueOf(maximum)) > 0
                || (integer && fallback.stripTrailingZeros().scale() > 0)
                || !Double.isFinite(fallback.doubleValue()) || fallback.doubleValue() == 0) throw invalid();
        return new Parameter(key, fallback.doubleValue());
    }

    private static void symbol(JsonReader reader, String expected) throws IOException {
        if (reader.peek() != JsonToken.STRING || !expected.equals(reader.nextString())) throw invalid();
    }

    private static BigDecimal number(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.NUMBER) throw invalid();
        return new BigDecimal(reader.nextString());
    }

    private static IOException invalid() { return new IOException("ビルドアップ宣言の項目が不正です"); }

    public Resolved resolve(JsonObject params) {
        return new Resolved(duration.exactInt(params), rangedRatio.resolve(params), energyRatio.resolve(params), pulseInterval);
    }
}
