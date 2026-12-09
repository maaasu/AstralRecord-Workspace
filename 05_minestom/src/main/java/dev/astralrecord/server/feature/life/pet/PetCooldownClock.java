package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonElement;
import java.util.LinkedHashMap;
import java.util.Map;

/** Paper の絶対時刻を、時計調整で伸縮しない Minestom 内部時刻へ換算する。 */
final class PetCooldownClock {
    static final String BASIC_ATTACK = "__basic_attack";
    private static final long MAX_REMAINING_MILLIS = 3_600_000L;

    private PetCooldownClock() {}

    static Map<String, Long> parse(JsonElement input) {
        if (input == null || !input.isJsonObject()) return Map.of();
        var dates = new LinkedHashMap<String, Long>();
        for (var record : input.getAsJsonObject().entrySet()) {
            var id = record.getKey();
            var time = record.getValue();
            if (id.isBlank() || id.length() > 128 || !time.isJsonPrimitive()
                    || !time.getAsJsonPrimitive().isNumber()) continue;
            try {
                long expires = time.getAsBigDecimal().longValueExact();
                if (expires > 0) dates.put(id, expires);
            } catch (ArithmeticException | NumberFormatException invalid) {
                // API timestamps are integer milliseconds, never decimals or overflow values.
            }
        }
        return Map.copyOf(dates);
    }

    static long due(long expiresAt, long wallNow, long monotonicNow) {
        if (wallNow < 0 || monotonicNow < 0 || expiresAt <= wallNow) return monotonicNow;
        long remaining = Math.min(MAX_REMAINING_MILLIS, expiresAt - wallNow);
        return monotonicNow > Long.MAX_VALUE - remaining ? Long.MAX_VALUE : monotonicNow + remaining;
    }
}
