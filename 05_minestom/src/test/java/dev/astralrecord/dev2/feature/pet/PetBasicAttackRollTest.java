package dev.astralrecord.dev2.feature.pet;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.combat.CombatDefense;
import java.util.Map;
import org.junit.Test;

public final class PetBasicAttackRollTest {
    private static final PetData.BasicAttack WOLF = new PetData.BasicAttack(.35, 3000, 3);
    private static final PetData.PowerInheritance FULL = new PetData.PowerInheritance(1, 1, 20);

    @Test public void ordinaryAttackModifiersAndOwnerPenetrationAreNotInherited() {
        var stats = Map.of("ATTACK", 100d, "NORMAL_ATTACK_DAMAGE_INCREASE", 1000d,
                "SKILL_DAMAGE_INCREASE", 1000d, "DEFENSE_PENETRATION_RATE", 100d);
        var target = new CombatDefense(0, 50, 50, 0, 0);
        var result = PetBasicAttackRoll.resolve(key -> stats.getOrDefault(key, 0d), FULL, 0, WOLF, target, () -> .9);
        assertTrue(result.hit());
        assertFalse(result.critical());
        assertEquals(100d, result.power(), .001);
        assertEquals(17.5d, result.damage(), .001);
    }

    @Test public void ownerAccuracyFloorAndCriticalMultiplierMatchPaper() {
        var stats = Map.of("ATTACK", 100d, "ACCURACY", 30d, "CRITICAL_RATE", 100d, "CRITICAL_DAMAGE", 200d);
        var evading = new CombatDefense(20, 0, 0, 0, 0);
        var hit = PetBasicAttackRoll.resolve(key -> stats.getOrDefault(key, 0d), FULL, 0, WOLF, evading, () -> .79);
        assertTrue(hit.critical());
        assertEquals(70d, hit.damage(), .001);
        var miss = PetBasicAttackRoll.resolve(key -> stats.getOrDefault(key, 0d), FULL, 0, WOLF, evading, () -> .8);
        assertFalse(miss.hit());
        assertEquals(0d, miss.damage(), .001);
    }
}
