package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import dev.astralrecord.server.infrastructure.master.MasterData;

/** ガード増減だけを返す不変の準備済み宣言。プレイヤー、時計、状態、ゲストを保持しない。 */
public final class GuardConvertProgram {
    private record Bounds(BigDecimal min, BigDecimal max, boolean integer) {
        private Bounds(long min, long max, boolean integer) {
            this(BigDecimal.valueOf(min), BigDecimal.valueOf(max), integer);
        }
        public boolean permits(BigDecimal value) {
            return value.compareTo(min) >= 0 && value.compareTo(max) <= 0
                    && (!integer || value.stripTrailingZeros().scale() <= 0)
                    && Double.isFinite(value.doubleValue());
        }
    }
    // ゲストに許す入力域のみ。実際の点数・待ち・割合は承認済み宣言を使う。
    private static final Map<String, Bounds> RANGES = Map.of(
            "schemaVersion", new Bounds(1, 1, true),
            "guardPerLevel", new Bounds(new BigDecimal("0.001"), BigDecimal.valueOf(1000), false),
            "gainPerShare", new Bounds(new BigDecimal("0.001"), BigDecimal.valueOf(1000), false),
            "decayDelayTicks", new Bounds(1, 72_000, true),
            "decayIntervalTicks", new Bounds(1, 72_000, true),
            "decayShare", new Bounds(new BigDecimal("0.001"), BigDecimal.ONE, false));

    public record Published(MasterData.Snapshot master, String generation, GuardConvertProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Blank guard script generation");
            Objects.requireNonNull(program);
        }
        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public record Maximum(double maximum, double current, boolean clearDecayAmount) {}
    public record Gain(double current, double delta, long lastGainTick, long lastDecayTick, double decayAmount) {}
    public record Decay(double current, double delta, long lastDecayTick, double decayAmount) {}

    private final double guardPerLevel, gainPerShare, decayShare;
    private final long decayDelayTicks, decayIntervalTicks;

    private GuardConvertProgram(Map<String, BigDecimal> values) {
        guardPerLevel = values.get("guardPerLevel").doubleValue();
        gainPerShare = values.get("gainPerShare").doubleValue();
        decayShare = values.get("decayShare").doubleValue();
        decayDelayTicks = values.get("decayDelayTicks").longValueExact();
        decayIntervalTicks = values.get("decayIntervalTicks").longValueExact();
    }

    public static GuardConvertProgram parse(String json) throws IOException {
        if (json == null || json.length() > 1024) throw new IOException("ガードコンバート宣言が上限を超えています");
        var values = new HashMap<String, BigDecimal>();
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                var key = reader.nextName();
                var bounds = RANGES.get(key);
                if (bounds == null || values.containsKey(key) || reader.peek() != JsonToken.NUMBER)
                    throw new IOException("ガードコンバート宣言の項目が不正です: " + key);
                var value = new BigDecimal(reader.nextString());
                if (!bounds.permits(value))
                    throw new IOException("ガードコンバート宣言の値が範囲外です: " + key);
                values.put(key, value);
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || values.size() != RANGES.size())
                throw new IOException("ガードコンバート宣言が過不足です");
            return new GuardConvertProgram(values);
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("ガードコンバート宣言を読み取れません", malformed);
        }
    }

    /** バインド要件を満たす最高レベルをホストが渡す（0は解除）。 */
    public Maximum maximum(int level, double current) {
        if (level < 0 || !nonnegative(current)) return null;
        double maximum = level * guardPerLevel;
        return new Maximum(maximum, Math.min(current, maximum), level == 0);
    }

    /** 無効・キャンセル済みの攻撃を除外し、盾後・肩代わり前の実被害をホストが渡す。 */
    public Gain gain(double current, double maximum, double raw, double healthAfterShield, double maxHealth, long tick) {
        if (!nonnegative(current) || !nonnegative(maximum) || maximum == 0 || current > maximum
                || !nonnegative(raw) || raw == 0 || !nonnegative(healthAfterShield)
                || !nonnegative(maxHealth) || maxHealth == 0 || tick < 0)
            return null;
        double amount = (Math.max(0d, 1d - healthAfterShield / raw) + healthAfterShield / maxHealth) * gainPerShare;
        if (!Double.isFinite(amount) || amount <= 0) return null;
        double next = Math.min(maximum, current + amount);
        return new Gain(next, next - current, tick, tick, 0d);
    }

    /** 既存戦闘時計から判定して減衰1回分を返す。一括追いつき・時計の更新は行わない。 */
    public Decay decay(double current, long tick, long lastGainTick, long lastDecayTick, double decayAmount) {
        if (!nonnegative(current) || current == 0 || !nonnegative(decayAmount)
                || tick < 0 || lastGainTick < 0 || lastDecayTick < 0
                || tick - lastGainTick < decayDelayTicks || tick - lastDecayTick < decayIntervalTicks)
            return null;
        double perInterval = decayAmount == 0 ? current * decayShare : decayAmount;
        double next = Math.max(0d, current - perInterval);
        return new Decay(next, next - current, tick, perInterval);
    }

    private static boolean nonnegative(double value) { return Double.isFinite(value) && value >= 0; }
}
