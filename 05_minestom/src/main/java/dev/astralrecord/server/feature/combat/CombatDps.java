package dev.astralrecord.server.feature.combat;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/** プレイヤーごとの確定与ダメージを記録し、HUD用の平均DPSを求める。 */
public final class CombatDps {
    private static final long RECORD_WINDOW_MILLIS = 1_000L;
    private static final long DISPLAY_WINDOW_MILLIS = 10_000L;

    private final LongSupplier clock;
    private final Map<UUID, DamageWindow> samplesByPlayer = new HashMap<>();

    public CombatDps(LongSupplier clock) {
        this.clock = clock;
    }

    public synchronized void recordDamage(UUID playerId, UUID accountId, double damage) {
        if (damage <= 0 || !Double.isFinite(damage)) return;

        long now = clock.getAsLong();
        DamageWindow window = currentWindow(playerId, accountId);
        if (window == null) {
            window = new DamageWindow(accountId, new ArrayDeque<>());
            samplesByPlayer.put(playerId, window);
        }
        // Paperと同様、記録時は1秒を超えた標本を捨て、表示時は残った標本を10秒で平均する。
        discardExpired(window.samples(), now, RECORD_WINDOW_MILLIS);
        window.samples().addLast(new DamageSample(now, damage));
    }

    public synchronized double averageDps(UUID playerId, UUID accountId) {
        DamageWindow window = currentWindow(playerId, accountId);
        if (window == null) return 0;

        var samples = window.samples();
        discardExpired(samples, clock.getAsLong(), DISPLAY_WINDOW_MILLIS);
        if (samples.isEmpty()) {
            samplesByPlayer.remove(playerId);
            return 0;
        }

        double total = 0;
        for (var sample : samples) {
            total += sample.damage();
        }
        return total * 1000.0 / DISPLAY_WINDOW_MILLIS;
    }

    public synchronized void clear(UUID playerId) {
        samplesByPlayer.remove(playerId);
    }

    /** DPSを表示しないキャラクターへの切り替えでも、直前の集計を破棄する。 */
    public synchronized void selectCharacter(UUID playerId, UUID accountId) {
        currentWindow(playerId, accountId);
    }

    private DamageWindow currentWindow(UUID playerId, UUID accountId) {
        DamageWindow window = samplesByPlayer.get(playerId);
        if (window != null && !window.accountId().equals(accountId)) {
            samplesByPlayer.remove(playerId);
            return null;
        }
        return window;
    }

    private static void discardExpired(ArrayDeque<DamageSample> samples, long now, long windowMillis) {
        while (!samples.isEmpty() && now - samples.getFirst().timeMillis() > windowMillis) {
            samples.removeFirst();
        }
    }

    private record DamageSample(long timeMillis, double damage) {}
    private record DamageWindow(UUID accountId, ArrayDeque<DamageSample> samples) {}
}
