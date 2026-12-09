package dev.astralrecord.server.feature.mob;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Map;

/** 旧版のMobシールドはマスターで定義され、破壊前には回復しない。 */
final class MobShield {
    private final boolean depletionOnly;
    private final long rechargeTicks;
    private final double restored;
    private double current;
    private double displayCapacity;
    private long rechargeAt = -1;

    private MobShield(double initial, double restored, long rechargeTicks, boolean depletionOnly) {
        this.current = this.displayCapacity = initial;
        this.restored = restored;
        this.rechargeTicks = rechargeTicks;
        this.depletionOnly = depletionOnly;
    }

    static MobShield from(JsonElement master, Map<String, Double> stats) {
        if (master == null || master.isJsonNull()) {
            // 独立した盾設定がない既存Minestom定義の挙動は変えない。
            double fallback = nonnegative(stats.getOrDefault("MAX_SHIELD", 0d));
            return new MobShield(fallback, fallback, 100, false);
        }
        if (!(master instanceof JsonObject row)
                || !(row.get("enabled") instanceof JsonPrimitive enabled) || !enabled.isBoolean()
                || !enabled.getAsBoolean()) return new MobShield(0, 0, -1, true);
        double max = nonnegative(number(row.get("max"), 0));
        double seconds = number(row.get("rechargeTimeSeconds"), Double.NaN);
        double restored = nonnegative(number(row.get("rechargeAmount"), max));
        long ticks = -1;
        if (Double.isFinite(seconds)) {
            double reduction = Math.clamp(nonnegative(stats.getOrDefault("SHIELD_RECHARGE_REDUCTION", 0d)), 0, 100);
            long ms = Math.round(nonnegative(seconds) * 1000d * (1d - reduction / 100d));
            ticks = ms / 50L + (ms % 50L == 0 ? 0 : 1);
        }
        return new MobShield(max, restored, ticks, true);
    }

    double current() { return current; }
    double displayCapacity() { return displayCapacity; }

    double absorb(double damage, double multiplier, long tick) {
        if (current <= 0 || damage <= 0 || multiplier <= 0 || !Double.isFinite(damage)
                || !Double.isFinite(multiplier)) return 0;
        double consumed = Math.min(current, damage * multiplier);
        current -= consumed;
        if (rechargeTicks >= 0 && (!depletionOnly || current <= 0))
            rechargeAt = tick + Math.min(rechargeTicks, Long.MAX_VALUE - tick);
        return consumed;
    }

    void update(long tick, boolean healingPermitted) {
        if (rechargeAt < 0 || tick < rechargeAt || !healingPermitted) return;
        rechargeAt = -1;
        current = displayCapacity = restored;
    }

    private static double number(JsonElement field, double fallback) {
        if (!(field instanceof JsonPrimitive value) || !value.isNumber()) return fallback;
        var n = value.getAsDouble();
        return Double.isFinite(n) ? n : fallback;
    }

    private static double nonnegative(double value) { return Double.isFinite(value) ? Math.max(value, 0) : 0; }
}
