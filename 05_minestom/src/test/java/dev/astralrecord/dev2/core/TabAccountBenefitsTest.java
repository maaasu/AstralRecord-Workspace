package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public final class TabAccountBenefitsTest {
    private static final Instant NOW = Instant.parse("2026-12-07T16:00:00Z");
    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID ACCOUNT = UUID.randomUUID();

    @Test public void tabReadNeverSchedulesAndExpiryLowersTierEvenIfTheApiIsUnavailable() {
        var jobs = new ArrayDeque<Runnable>();
        var reads = new AtomicInteger();
        var owner = new TabAccountBenefits.Owner(UUID.randomUUID(), ACCOUNT, 1);
        try (var benefits = new TabAccountBenefits(account -> {
            if (reads.incrementAndGet() > 1) throw new IOException("unavailable");
            return snapshot(account, "ASTRALDER", NOW.plusSeconds(90), NOW.plusSeconds(70), 5);
        }, jobs::addLast)) {
            assertEquals(TabAccountBenefits.Tier.NONE, benefits.currentTier(owner, NOW));
            assertTrue(jobs.isEmpty());
            benefits.refresh(owner, NOW);
            benefits.refresh(owner, NOW.plusSeconds(1));
            assertEquals(1, jobs.size());
            assertEquals(0, reads.get());
            jobs.removeFirst().run();
            // Only the owner that asks for a refresh on the tick applies the completed read.
            assertEquals(TabAccountBenefits.Tier.NONE, benefits.currentTier(owner, NOW));
            benefits.refresh(owner, NOW);
            assertEquals(TabAccountBenefits.Tier.ASTRALDER, benefits.currentTier(owner, NOW));
            benefits.refresh(owner, NOW.plusSeconds(59));
            assertTrue(jobs.isEmpty());
            benefits.refresh(owner, NOW.plusSeconds(60));
            jobs.removeFirst().run();
            benefits.refresh(owner, NOW.plusSeconds(60));
            benefits.refresh(owner, NOW.plusSeconds(74));
            assertTrue(jobs.isEmpty());
            assertEquals(TabAccountBenefits.Tier.ASTRALDER, benefits.currentTier(owner, NOW.plusSeconds(69)));
            assertEquals(TabAccountBenefits.Tier.DONER, benefits.currentTier(owner, NOW.plusSeconds(70)));
            assertEquals(TabAccountBenefits.Tier.NONE, benefits.currentTier(owner, NOW.plusSeconds(90)));
            assertEquals(2, reads.get());
        }
    }

    @Test public void lateReadCannotPublishForDifferentAccountGenerationOrReconnection() {
        var jobs = new ArrayDeque<Runnable>();
        var connection = UUID.randomUUID();
        var original = new TabAccountBenefits.Owner(connection, ACCOUNT, 1);
        var replaced = new TabAccountBenefits.Owner(connection, UUID.randomUUID(), 2);
        var sameAccountNewGeneration = new TabAccountBenefits.Owner(connection, replaced.account(), 3);
        var reconnect = new TabAccountBenefits.Owner(UUID.randomUUID(), replaced.account(), 1);
        try (var benefits = new TabAccountBenefits(account -> ACCOUNT.equals(account)
                ? snapshot(account, "ASTRALDER", null, NOW.plusSeconds(120), 1)
                : snapshot(account, "DONER", NOW.plusSeconds(120), null, 0), jobs::addLast)) {
            benefits.refresh(original, NOW);
            benefits.refresh(replaced, NOW);
            jobs.removeFirst().run();
            benefits.refresh(replaced, NOW);
            assertEquals(TabAccountBenefits.Tier.NONE, benefits.currentTier(replaced, NOW));
            assertEquals(TabAccountBenefits.Tier.NONE, benefits.currentTier(original, NOW));
            jobs.removeFirst().run();
            benefits.refresh(replaced, NOW);
            assertEquals(TabAccountBenefits.Tier.DONER, benefits.currentTier(replaced, NOW));
            benefits.refresh(sameAccountNewGeneration, NOW);
            assertEquals(TabAccountBenefits.Tier.NONE, benefits.currentTier(sameAccountNewGeneration, NOW));
            benefits.retainConnections(Set.of());
            jobs.removeFirst().run();
            benefits.refresh(reconnect, NOW);
            assertEquals(TabAccountBenefits.Tier.NONE, benefits.currentTier(reconnect, NOW));
            assertEquals(TabAccountBenefits.Tier.NONE, benefits.currentTier(sameAccountNewGeneration, NOW));
        }
    }

    @Test public void malformedOrUnconfirmedDataCannotPromoteTheTier() throws Exception {
        var unconfirmedFutureTier = snapshot(ACCOUNT, "NONE", NOW.plusSeconds(30), NOW.plusSeconds(60), 0);
        assertEquals(TabAccountBenefits.Tier.NONE,
                TabAccountBenefits.parse(ACCOUNT, unconfirmedFutureTier).tierAt(NOW));
        var confirmedDoner = snapshot(ACCOUNT, "DONER", NOW.plusSeconds(30), NOW.plusSeconds(60), 0);
        assertEquals(TabAccountBenefits.Tier.DONER, TabAccountBenefits.parse(ACCOUNT, confirmedDoner).tierAt(NOW));
        assertThrows(IOException.class, () -> TabAccountBenefits.parse(UUID.randomUUID(), confirmedDoner));
        var wrongExpiry = confirmedDoner.deepCopy();
        wrongExpiry.addProperty("vipExpiresAt", NOW.plusSeconds(40).toString());
        assertThrows(IOException.class, () -> TabAccountBenefits.parse(ACCOUNT, wrongExpiry));
        var nonInteger = confirmedDoner.deepCopy();
        nonInteger.addProperty("instancePriorityUses", 0.5);
        assertThrows(IOException.class, () -> TabAccountBenefits.parse(ACCOUNT, nonInteger));
        var unknown = confirmedDoner.deepCopy();
        unknown.addProperty("vipTier", "ADMIN");
        assertThrows(IOException.class, () -> TabAccountBenefits.parse(ACCOUNT, unknown));
    }

    @Test public void velocityReceivesOnlyTheConfirmedVipAndBothExistingLevels() throws Exception {
        var character = new CharacterState(PLAYER, ACCOUNT, "アルネ", 0, 0, 24, 0, "hunter",
                "狩人", 9, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(),
                new CharacterHealth(20, Map.of()));
        var profile = TabProfiles.PublicProfile.from(character, null, true, TabAccountBenefits.Tier.DONER);
        try (var packet = new DataInputStream(new ByteArrayInputStream(
                TabProfiles.encode(PLAYER, "Player", "EnvironmentSpecific", profile)))) {
            assertEquals("metadata", packet.readUTF());
            assertEquals(PLAYER.toString(), packet.readUTF());
            assertEquals("Player", packet.readUTF());
            assertEquals("EnvironmentSpecific", packet.readUTF());
            assertEquals("アルネ#0", packet.readUTF());
            assertEquals(9, packet.readInt());
            assertEquals("狩人", packet.readUTF());
            assertTrue(packet.readBoolean());
            assertEquals(0, packet.readInt());
            assertFalse(packet.readBoolean());
            assertFalse(packet.readBoolean());
            assertEquals("DONER", packet.readUTF());
            assertEquals(24, packet.readInt());
            assertEquals(-1, packet.read());
        }
        assertEquals(TabAccountBenefits.Tier.NONE, TabProfiles.PublicProfile.unselected("Player").vipTier());
    }

    @Test public void dailyAwardDraftKeepsSameRetryIdAndRequiresTheExactCurrentOwnerAndReceipt() throws Exception {
        var owner = new TabAccountBenefits.Owner(UUID.randomUUID(), ACCOUNT, 4);
        var claim = TabAccountBenefits.DailyLogin.prepare(owner);
        assertEquals(claim.body(), claim.body());
        assertNotEquals(claim.operationId(), TabAccountBenefits.DailyLogin.prepare(owner).operationId());
        var reply = claim.body();
        reply.addProperty("status", "COMPLETED");
        reply.add("benefits", snapshot(ACCOUNT, "ASTRALDER", null, NOW.plusSeconds(100), 6));
        reply.addProperty("awardedPriorityUses", 1);
        var result = claim.confirmedFor(owner, reply);
        assertEquals(1, result.awardedUses());
        assertEquals(6, result.benefits().priorityUses());
        assertNull(claim.confirmedFor(new TabAccountBenefits.Owner(owner.connection(), ACCOUNT, 5), reply));
        var otherReceipt = reply.deepCopy();
        otherReceipt.addProperty("operationId", UUID.randomUUID().toString());
        assertThrows(IOException.class, () -> claim.confirmedFor(owner, otherReceipt));
        var invalidGrant = reply.deepCopy();
        invalidGrant.addProperty("awardedPriorityUses", 2);
        assertThrows(IOException.class, () -> claim.confirmedFor(owner, invalidGrant));
    }

    private static JsonObject snapshot(UUID account, String tier, Instant doner, Instant astralder, long uses) {
        var reply = new JsonObject();
        reply.addProperty("accountId", account.toString());
        reply.addProperty("vipTier", tier);
        reply.addProperty("instancePriorityUses", uses);
        date(reply, "donerExpiresAt", doner);
        date(reply, "astralderExpiresAt", astralder);
        date(reply, "vipExpiresAt", switch (tier) { case "DONER" -> doner; case "ASTRALDER" -> astralder; default -> null; });
        return reply;
    }

    private static void date(JsonObject row, String name, Instant value) {
        if (value == null) row.add(name, JsonNull.INSTANCE);
        else row.addProperty(name, value.toString());
    }
}
