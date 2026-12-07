package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.skill.SkillCasting;
import org.junit.Test;

public class SkillFootworkTest {
    @Test public void failedPaymentDoesNotSpendChargeAndRechargeIsSequential() {
        var footwork = new SkillFootwork();
        var cast = new SkillCasting();
        footwork.recharge(5, 1);
        assertFalse(footwork.spend(5, cast, 15));
        assertTrue(footwork.spend(5, cast, 0));
        assertTrue(footwork.spend(6, cast, 0));
        footwork.recharge(44, 1);
        assertFalse(footwork.spend(44, cast, 0));
        footwork.recharge(45, 1);
        assertTrue(footwork.spend(45, cast, 0));
        assertFalse(footwork.spend(45, cast, 0));
        footwork.recharge(85, 1);
        assertTrue(footwork.spend(85, cast, 0));
    }

    @Test public void directHitsAreNegatedOnlyDuringTheArmedWindow() {
        var footwork = new SkillFootwork();
        var cast = new SkillCasting();
        assertEquals(SkillFootwork.Evade.NONE, footwork.evade(6, cast));
        footwork.dodged(7, 8, 30);
        assertEquals(SkillFootwork.Evade.FIRST, footwork.evade(7, cast));
        assertEquals(SkillFootwork.Evade.REPEAT, footwork.evade(14, cast));
        assertEquals(SkillFootwork.Evade.NONE, footwork.evade(15, cast));
    }
}
