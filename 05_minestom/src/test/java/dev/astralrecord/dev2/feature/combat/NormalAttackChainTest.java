package dev.astralrecord.dev2.feature.combat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.time.Duration;
import org.junit.Test;

public final class NormalAttackChainTest {
    @Test public void progressKeepsActualSharedDurationUntilReadyOrReset() {
        var chain = new NormalAttackChain();
        chain.begin(100, 1000, 50, 200, 20, 0, false);
        assertEquals(20, chain.cooldownDuration(100));
        assertEquals(9, chain.remaining(111));
        assertEquals(20, chain.cooldownDuration(111));
        assertEquals(0, chain.cooldownDuration(120));
        chain.clear();
        assertEquals(0, chain.cooldownDuration(100));
    }

    @Test
    public void appliesPaperDegradationDelayAndRecovery() {
        var chain = new NormalAttackChain();
        for (int i = 0; i < 6; i++) {
            assertEquals(1d, chain.begin(i * 20L, i, 10, 100, 0, 2, true).damageMultiplier(), 0d);
        }
        assertEquals(.9d, chain.begin(120, 6, 10, 100, 0, 2, true).damageMultiplier(), 0d);
        assertEquals(1, chain.degradation(6).stage());
        long recovered = Duration.ofSeconds(10).toNanos() + 6;
        assertNull(chain.degradation(recovered));
        assertEquals(1d, chain.begin(140, recovered, 10, 100, 0, 2, true).damageMultiplier(), 0d);
    }

    @Test
    public void appliesCooldownReductionBeforeAttackSpeed() {
        var chain = new NormalAttackChain();
        // ceil(17 x 0.7) = 12。攻撃速度110では ceil(12 / 1.1) = 11。
        assertEquals(1d, chain.begin(0, 0, 17, 110, 30, 0, true).damageMultiplier(), 0d);
        assertNull(chain.begin(10, 0, 7, 110, 30, 0, true));
        assertEquals(1d, chain.begin(11, 0, 7, 110, 30, 0, true).damageMultiplier(), 0d);
    }
}
