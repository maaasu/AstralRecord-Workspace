package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.skill.SkillCasting;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SkillFootworkTest {
    @Test public void fieldDeathRefillsSpentManaEnergyAndDodgesAtTheCurrentCaps() {
        var footwork = new SkillFootwork();
        var cast = new SkillCasting();
        var before = java.util.Map.of("MAX_MANA", 110d, "MAX_ENERGY", 120d, "MAX_SHIELD", 20d, "DODGE_COUNT", 1d);
        SkillActions.refillFieldDeathResources(cast, footwork, before, true);
        assertTrue(footwork.spend(1, cast, 15));
        assertTrue(cast.consume(java.util.Map.of(dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.MANA, 30d)));
        cast.grantTemporaryShield(15, 100);
        assertEquals(80d, cast.currentMana(), 0);
        assertEquals(1, footwork.chargeView(1).current());

        var after = java.util.Map.of("MAX_MANA", 100d, "MAX_ENERGY", 100d, "MAX_SHIELD", 25d, "DODGE_COUNT", 2d);
        SkillActions.refillFieldDeathResources(cast, footwork, after, true);
        assertEquals(100d, cast.currentMana(), 0);
        assertEquals(25d, cast.currentShield(), 0);
        assertEquals(new DodgeChargeHud.State(3, 3, 0), footwork.chargeView(2));
        assertTrue(cast.consume(java.util.Map.of(dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.ENERGY, 100d)));
        assertFalse(cast.consume(java.util.Map.of(dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.ENERGY, 1d)));
        SkillActions.refillFieldDeathResources(cast, footwork, after, false);
        assertEquals(0d, cast.currentShield(), 0);
    }

    @Test public void levelGainRefillsResourcesWithoutDroppingAnActiveTemporaryShieldOrDodge() {
        var footwork = new SkillFootwork();
        var cast = new SkillCasting();
        SkillActions.refillFieldDeathResources(cast, footwork,
                java.util.Map.of("MAX_MANA", 100d, "MAX_ENERGY", 100d, "MAX_SHIELD", 20d), true);
        assertTrue(cast.consumeShield(10d));
        cast.grantTemporaryShield(11d, 20);
        assertTrue(footwork.spend(5, cast, 15d));
        footwork.dodged(5, 8, 0d);

        SkillActions.refillLevelUpResources(cast, footwork,
                java.util.Map.of("MAX_MANA", 130d, "MAX_ENERGY", 110d, "MAX_SHIELD", 30d, "DODGE_COUNT", 2d), true);
        assertEquals(130d, cast.currentMana(), 0d);
        assertEquals(21d, cast.currentShield(), 0d);
        assertTrue(cast.consume(java.util.Map.of(dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.ENERGY, 110d)));
        assertEquals(new DodgeChargeHud.State(3, 3, 0), footwork.chargeView(6));
        assertEquals(SkillFootwork.Evade.FIRST, footwork.evade(6, cast));

        var ordinary = new SkillCasting();
        SkillActions.refillLevelUpResources(ordinary, new SkillFootwork(), java.util.Map.of("MAX_SHIELD", 30d), true);
        assertEquals(30d, ordinary.currentShield(), 0d);
        SkillActions.refillLevelUpResources(ordinary, new SkillFootwork(), java.util.Map.of("MAX_SHIELD", 30d), false);
        assertEquals(0d, ordinary.currentShield(), 0d);
    }

    @Test public void dodgePromptOnlyExistsInsideTheSameShortPressWindow() {
        var footwork = new SkillFootwork();
        assertEquals(Component.empty(), footwork.dodgeWindowHud(10));
        footwork.start(Vec.ZERO, 10);
        assertEquals("DODGE ", ((TextComponent) footwork.dodgeWindowHud(10)).content());
        assertEquals(10, ((TextComponent) footwork.dodgeWindowHud(10).children().getFirst()).content().length());
        assertEquals(2, ((TextComponent) footwork.dodgeWindowHud(14).children().getFirst()).content().length());
        assertEquals(Component.empty(), footwork.dodgeWindowHud(15));
        footwork.start(Vec.ZERO, 20);
        footwork.release();
        assertEquals(Component.empty(), footwork.dodgeWindowHud(21));
    }

    @Test public void aBlockedTickCancelsAPreviousPressEvenWhileSneakStaysHeld() {
        var footwork = new SkillFootwork();
        assertTrue(footwork.needsSneakCheck(true));
        assertTrue(footwork.observeSneak(true, false));
        footwork.start(Vec.ZERO, 10);
        assertTrue(footwork.needsSneakCheck(true));
        assertFalse(footwork.observeSneak(true, true));
        assertEquals(Component.empty(), footwork.dodgeWindowHud(11));
        assertFalse(footwork.needsSneakCheck(true));
        assertTrue(footwork.observeSneak(false, false));
        assertNull(footwork.release());
        assertEquals(1, footwork.chargeView(12).current());

        assertTrue(footwork.observeSneak(true, false));
        footwork.start(Vec.ZERO, 13);
        assertTrue(footwork.observeSneak(false, false));
        assertEquals(new SkillFootwork.Start(Vec.ZERO, 13), footwork.release());
    }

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

    @Test public void additionalCapacityWaitsForRechargeAndReducingCapKeepsCurrentCharges() {
        var footwork = new SkillFootwork();
        var cast = new SkillCasting();
        footwork.recharge(5, 0);
        assertEquals(new DodgeChargeHud.State(1, 1, 0), footwork.chargeView(5));
        footwork.recharge(10, 2);
        assertEquals(new DodgeChargeHud.State(1, 3, 1), footwork.chargeView(10));
        footwork.recharge(49, 2);
        assertEquals(1, footwork.chargeView(49).current());
        footwork.recharge(50, 2);
        assertEquals(2, footwork.chargeView(50).current());
        footwork.recharge(55, 1);
        assertEquals(new DodgeChargeHud.State(2, 2, 0), footwork.chargeView(55));
        assertTrue(footwork.spend(56, cast, 0));
        footwork.recharge(90, 1);
        assertEquals(1, footwork.chargeView(90).current());
        footwork.recharge(96, 1);
        assertEquals(new DodgeChargeHud.State(2, 2, 0), footwork.chargeView(96));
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
