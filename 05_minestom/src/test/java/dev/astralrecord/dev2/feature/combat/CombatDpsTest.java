package dev.astralrecord.dev2.feature.combat;

import static org.junit.Assert.assertEquals;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

public final class CombatDpsTest {
    private final AtomicLong clock = new AtomicLong();
    private final CombatDps dps = new CombatDps(clock::get);
    private final UUID player = UUID.randomUUID();
    private final UUID account = UUID.randomUUID();

    @Test
    public void discardsHitsOlderThanOneSecondWhenRecordingAnotherHit() {
        dps.recordDamage(player, account, 100);
        clock.set(2_000);
        assertEquals(10.0, dps.averageDps(player, account), 0.0);

        dps.recordDamage(player, account, 100);
        assertEquals(10.0, dps.averageDps(player, account), 0.0);
    }

    @Test
    public void sumsHitsWithinOneSecondIncludingTheBoundary() {
        dps.recordDamage(player, account, 100);
        clock.set(500);
        dps.recordDamage(player, account, 100);
        clock.set(1_000);
        dps.recordDamage(player, account, 100);

        assertEquals(30.0, dps.averageDps(player, account), 0.0);
    }

    @Test
    public void averagesOverTenSecondsAndIncludesTheBoundary() {
        dps.recordDamage(player, account, 100);

        clock.set(10_000);
        assertEquals(10.0, dps.averageDps(player, account), 0.0);
        clock.set(10_001);
        assertEquals(0.0, dps.averageDps(player, account), 0.0);
    }

    @Test
    public void excludesNonPositiveAndNonFiniteDamage() {
        dps.recordDamage(player, account, 12.5);
        dps.recordDamage(player, account, 0);
        dps.recordDamage(player, account, -7.5);
        dps.recordDamage(player, account, Double.NaN);
        dps.recordDamage(player, account, Double.POSITIVE_INFINITY);

        assertEquals(1.25, dps.averageDps(player, account), 0.0);
    }

    @Test
    public void clearsOnlyTheSpecifiedPlayersDamage() {
        UUID other = UUID.randomUUID();
        dps.recordDamage(player, account, 20);
        dps.recordDamage(other, other, 30);
        dps.clear(player);

        assertEquals(0.0, dps.averageDps(player, account), 0.0);
        assertEquals(3.0, dps.averageDps(other, other), 0.0);
        dps.recordDamage(player, account, 10);
        assertEquals(1.0, dps.averageDps(player, account), 0.0);
    }

    @Test
    public void discardsThePreviousCharactersDamageOnDisplayOrHit() {
        UUID otherAccount = UUID.randomUUID();
        dps.recordDamage(player, account, 20);
        assertEquals(0.0, dps.averageDps(player, otherAccount), 0.0);
        assertEquals(0.0, dps.averageDps(player, account), 0.0);

        dps.recordDamage(player, account, 30);
        dps.recordDamage(player, otherAccount, 10);
        assertEquals(1.0, dps.averageDps(player, otherAccount), 0.0);
    }

    @Test
    public void keepsDamageOnSameCharacterReloadAndDiscardsItWhenSwitchingWithoutDisplay() {
        dps.recordDamage(player, account, 20);
        dps.selectCharacter(player, account);
        assertEquals(2.0, dps.averageDps(player, account), 0.0);

        dps.selectCharacter(player, UUID.randomUUID());
        dps.selectCharacter(player, account);
        assertEquals(0.0, dps.averageDps(player, account), 0.0);
    }
}
