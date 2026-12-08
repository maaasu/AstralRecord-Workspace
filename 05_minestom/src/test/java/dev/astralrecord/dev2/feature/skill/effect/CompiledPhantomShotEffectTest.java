package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Hit;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class CompiledPhantomShotEffectTest {
    private static final long TWO_SECONDS = TimeUnit.SECONDS.toNanos(2);
    private static final Hit HP = new Hit(true, false, false, false, 10f, 0f, 10d);
    private static final Hit SHIELD = new Hit(true, false, false, false, 0f, 10f, 0d);

    @Test public void shieldOnlyCountsAtTheInclusiveBoundaryAndFirstHitOnlyStartsTheWindow() {
        var chain = new CompiledPhantomShotEffect.HitChain(TWO_SECONDS);
        assertFalse(chain.observe(SHIELD, -4_000_000_000L));
        assertTrue(chain.observe(HP, -2_000_000_000L));
        assertFalse(chain.observe(SHIELD, 1L));
        assertTrue(chain.observe(HP, 2L));
    }

    @Test public void evasionAndBlockedHitsCannotRefreshAnotherCastsWindow() {
        var first = new CompiledPhantomShotEffect.HitChain(TWO_SECONDS);
        var second = new CompiledPhantomShotEffect.HitChain(TWO_SECONDS);
        assertFalse(first.observe(HP, 0L));
        assertFalse(first.observe(Hit.MISSED, TWO_SECONDS - 2));
        assertFalse(first.observe(Hit.BLOCKED, TWO_SECONDS - 1));
        assertFalse(first.observe(HP, TWO_SECONDS + 1));
        assertFalse(second.observe(HP, TWO_SECONDS + 1));
        assertTrue(first.observe(SHIELD, TWO_SECONDS + 2));
        assertTrue(second.observe(SHIELD, TWO_SECONDS + 3));
    }
}
