package dev.astralrecord.dev2.feature.combat;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/** 直近10秒の確定与ダメージからプレイヤーごとの平均DPSを求める。 */
public final class CombatDps {
    private static final long WINDOW_MILLIS = 10_000L;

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
        // Paperの記録時の1秒制限で古い標本を失うと、表示が意図する10秒平均を計算できない。
        discardExpired(window.samples(), now);
        window.samples().addLast(new DamageSample(now, damage));
    }

    public synchronized double averageDps(UUID playerId, UUID accountId) {
        DamageWindow window = currentWindow(playerId, accountId);
        if (window == null) return 0;

        var samples = window.samples();
        discardExpired(samples, clock.getAsLong());
        if (samples.isEmpty()) {
            samplesByPlayer.remove(playerId);
            return 0;
        }

        double total = 0;
        for (var sample : samples) {
            total += sample.damage();
        }
        return total / (WINDOW_MILLIS / 1000.0);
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

    private static void discardExpired(ArrayDeque<DamageSample> samples, long now) {
        while (!samples.isEmpty() && now - samples.getFirst().timeMillis() > WINDOW_MILLIS) {
            samples.removeFirst();
        }
    }

    private record DamageSample(long timeMillis, double damage) {}
    private record DamageWindow(UUID accountId, ArrayDeque<DamageSample> samples) {}
}
