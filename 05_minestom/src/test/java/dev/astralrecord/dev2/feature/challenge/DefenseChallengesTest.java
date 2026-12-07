package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public final class DefenseChallengesTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();

    @Test
    public void scheduledTimeRemainsUtcWhenTheDatabaseDropsTheOffset() {
        var utc = java.time.Instant.parse("2026-12-05T09:00:00Z");
        assertEquals(utc, DefenseChallenges.scheduledAt("2026-12-05T09:00:00"));
        assertEquals(utc, DefenseChallenges.scheduledAt("2026-12-05T09:00:00Z"));
        assertEquals(utc, DefenseChallenges.scheduledAt("2026-12-05T18:00:00+09:00"));
    }

    @Test
    public void thirdDeathCanBeWaivedOnlyBeforeTheEliminationDeadline() {
        var member = new DefenseChallenges.Member(null, UUID.randomUUID());
        assertFalse(member.skillReviveAllowed(10));
        member.deaths = 3;
        member.eliminateAt = 15_000_000_010L;
        assertTrue(member.skillReviveAllowed(15_000_000_009L));
        assertFalse(member.skillReviveAllowed(15_000_000_010L));
        assertEquals(3, member.deaths);
        assertEquals(15_000_000_010L, member.eliminateAt);

        member.skillRevived(18_000_000_000L);
        assertEquals(2, member.deaths);
        assertEquals(0, member.eliminateAt);
        assertEquals(18_000_000_000L, member.protectedUntil);
        member.eliminated = true;
        assertFalse(member.skillReviveAllowed(18_000_000_000L));
    }

    @Test
    public void defenseUsesTheSharedAfkDecisionAndNeverCountsDisconnectedMembers() {
        net.minestom.server.MinecraftServer.init();
        var connection = new net.minestom.server.network.player.PlayerConnection() {
            @Override public void sendPacket(net.minestom.server.network.packet.server.SendablePacket packet) {}
            @Override public java.net.SocketAddress getRemoteAddress() {
                return new java.net.InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setClientState(net.minestom.server.network.ConnectionState.PLAY);
        connection.setServerState(net.minestom.server.network.ConnectionState.PLAY);
        var player = new net.minestom.server.entity.Player(connection,
                new net.minestom.server.network.player.GameProfile(UUID.randomUUID(), "DefenseAfk"));
        var member = new DefenseChallenges.Member(player, UUID.randomUUID());
        assertFalse(DefenseChallenges.inactive(member, p -> false));
        assertTrue(DefenseChallenges.inactive(member, p -> p == player));
        member.disconnectedAt = 1;
        assertTrue(DefenseChallenges.inactive(member, p -> { throw new AssertionError("not connected"); }));
    }

    @Test
    public void coreBarUsesCombatHealthAndRoundsLikePaper() {
        net.minestom.server.MinecraftServer.init();
        var core = dev.astralrecord.dev2.feature.mob.CombatMob.defenseCore(
                net.minestom.server.coordinate.Pos.ZERO, net.kyori.adventure.text.Component.text("防衛核"), 12_000, 0);
        try {
            var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
            assertEquals("防衛Lv3 | 防衛核 12000 / 12000", plain.serialize(DefenseChallenges.coreBarText(3, core)));
            float nativeMax = core.getHealth();
            core.setHealth(nativeMax * .625f);
            assertEquals("防衛Lv4 | 防衛核 7500 / 12000", plain.serialize(DefenseChallenges.coreBarText(4, core)));
        } finally {
            core.remove();
        }
    }

    @Test
    public void journalPreservesRewardAndInterruptionIdsAcrossRepeatedRestarts() throws Exception {
        var path = files.getRoot().toPath().resolve("defense-runtime-state.json");
        UUID instance = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        var reward = delivery(run, instance, "rewards");
        var interrupted = delivery(run, instance, "report");
        interrupted.body().addProperty("event", "ABORTED");
        interrupted.body().addProperty("reason", "SERVER_RESTARTED");

        new DefenseJournal(path, "dev2").update(List.of(reward), interrupted);
        var restarted = new DefenseJournal(path, "dev2");
        assertEquals(List.of(reward, interrupted), restarted.batch());
        var restartedAgain = new DefenseJournal(path, "dev2");
        assertEquals(List.of(reward, interrupted), restartedAgain.batch());
        restartedAgain.acknowledge(List.of(reward));
        assertEquals(List.of(interrupted), new DefenseJournal(path, "dev2").batch());
    }

    private static DefenseJournal.Delivery delivery(UUID run, UUID instance, String action) {
        var body = new JsonObject();
        body.addProperty("operationId", UUID.randomUUID().toString());
        body.addProperty("instanceId", instance.toString());
        return new DefenseJournal.Delivery(run, action, body);
    }
}
