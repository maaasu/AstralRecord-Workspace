package dev.astralrecord.dev2.feature.skill.effect;

import static dev.astralrecord.dev2.feature.challenge.sunbird.SunbirdCadence.Attack.*;
import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.challenge.sunbird.SunbirdImpact;
import java.util.Map;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SunbirdStrikeEffectsTest {
    @Test public void bossFireSpellKeepsFireResistanceAndOnlyNovaGetsItsAccuracyBonus() {
        var boss = Map.of("ATTACK", 100d, "ACCURACY", 40d, "INTELLIGENCE", 0d, "CRITICAL_RATE", 0d);
        var flare = SunbirdImpact.ordinary(SOLAR_FLARE);
        var nova = SunbirdImpact.ordinary(SOLAR_NOVA);
        assertTrue(SunbirdStrikeEffects.calculate(boss, Map.of("EVASION", 40d), flare, () -> 20).evaded());
        assertFalse(SunbirdStrikeEffects.calculate(boss, Map.of("EVASION", 40d), nova, () -> 20).evaded());
        assertEquals(40d, boss.get("ACCURACY"), 0d);
        assertTrue(SunbirdStrikeEffects.calculate(boss, Map.of("EVASION", 40d), flare, () -> 20).evaded());
        var warm = SunbirdStrikeEffects.calculate(boss, Map.of(), nova, () -> 20);
        var resistant = SunbirdStrikeEffects.calculate(boss, Map.of("FIRE_RESISTANCE", 50d), nova, () -> 20);
        assertTrue(warm.amount() > 0);
        assertEquals(warm.amount() / 2, resistant.amount(), 0.00001);
    }

    @Test public void pushUsesHorizontalDirectionWithLegacyLiftAndASafeSamePointFallback() {
        var push = SunbirdStrikeEffects.push(Vec.ZERO, new Vec(0, 10, -3), .75);
        assertEquals(0, push.x(), 0d);
        assertEquals(-15, push.z(), 0.00001);
        assertEquals(7.75, push.y(), 0.00001);
        var samePosition = SunbirdStrikeEffects.push(Vec.ZERO, Vec.ZERO, 1.1);
        assertEquals(22, samePosition.x(), 0.00001);
        assertEquals(0, samePosition.z(), 0d);
        assertEquals(9.5, samePosition.y(), 0.00001);
    }
}
