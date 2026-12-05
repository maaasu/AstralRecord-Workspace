package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.core.FieldDefeatRewards.Candidate;
import dev.astralrecord.dev2.feature.channelboost.ChannelBoosts;
import dev.astralrecord.dev2.feature.skill.effect.SkillBuffs;
import dev.astralrecord.dev2.feature.status.CharacterCombat;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class FieldDefeatRewardsTest {
    private static final UUID FIELD = UUID.randomUUID();
    private static final UUID OTHER_FIELD = UUID.randomUUID();

    @Test
    public void includesEligibleAttackersRegardlessOfDistanceOrInstance() {
        UUID killer = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID dead = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        UUID nonGameplay = UUID.randomUUID();
        UUID disconnected = UUID.randomUUID();
        var candidates = Map.of(killer, new Candidate(FIELD, 0, 0, 0, true, false, false),
                first, at(FIELD, 100, 0, 0), second, at(OTHER_FIELD, 0, 0, 0),
                dead, new Candidate(FIELD, 0, 0, 0, true, true, true),
                offline, new Candidate(FIELD, 0, 0, 0, false, false, true),
                nonGameplay, new Candidate(FIELD, 0, 0, 0, true, false, false));
        assertEquals(List.of(first, second), FieldDefeatRewards.recipients(
                List.of(first, dead, second, offline, nonGameplay, disconnected, first), killer, List.of(), candidates));
    }

    @Test
    public void includesTheEligibleKillerWithoutAPartyOrRecordedAttackers() {
        UUID killer = UUID.randomUUID();
        assertEquals(List.of(killer), FieldDefeatRewards.recipients(
                List.of(), killer, List.of(), Map.of(killer, at(FIELD, 0, 0, 0))));
    }

    @Test
    public void appendsOnlyEligibleNearbyPartyMembersInOrderWithoutDuplicates() {
        UUID killer = UUID.randomUUID();
        UUID edge = UUID.randomUUID();
        UUID near = UUID.randomUUID();
        UUID inside = UUID.randomUUID();
        UUID far = UUID.randomUUID();
        UUID elsewhere = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        UUID dead = UUID.randomUUID();
        UUID nonGameplay = UUID.randomUUID();
        var candidates = Map.of(killer, at(FIELD, 0, 0, 0), edge, at(FIELD, 36, 48, 0),
                near, at(FIELD, 3, 0, 1), inside, at(FIELD, 0, 0, 59), far, at(FIELD, 36, 48, .01),
                elsewhere, at(OTHER_FIELD, 1, 0, 0),
                offline, new Candidate(FIELD, 0, 0, 0, false, false, true),
                dead, new Candidate(FIELD, 0, 0, 0, true, true, true),
                nonGameplay, new Candidate(FIELD, 0, 0, 0, true, false, false));
        assertEquals(List.of(near, killer, edge, inside), FieldDefeatRewards.recipients(List.of(near, killer, near), killer,
                List.of(killer, far, edge, near, elsewhere, inside, offline, dead, nonGameplay, edge), candidates));
    }

    @Test
    public void scalesExperienceByAbsoluteLevelGapWithAFloor() {
        assertEquals(100, FieldDefeatRewards.experience(100, 10, 10, 100));
        assertEquals(95, FieldDefeatRewards.experience(100, 11, 10, 100));
        assertEquals(90, FieldDefeatRewards.experience(100, 8, 10, 100));
        assertEquals(15, FieldDefeatRewards.experience(100, 10, 27, 100));
        assertEquals(10, FieldDefeatRewards.experience(100, 10, 28, 100));
        assertEquals(15, FieldDefeatRewards.experience(100, 80, 10, 150));
        assertEquals(1, FieldDefeatRewards.experience(1, 80, 10, 100));
        assertEquals(0, FieldDefeatRewards.experience(0, 10, 10, 150));
        assertEquals(0, FieldDefeatRewards.experience(-1, 10, 10, 150));
    }

    @Test
    public void roundsLevelAdjustmentBeforeApplyingTheExperienceRate() {
        assertEquals(15, FieldDefeatRewards.experience(16, 12, 10, 110));
        assertEquals(0, FieldDefeatRewards.experience(1, 12, 10, 49));
    }

    @Test
    public void rollsTheSelectedWeaponsRewardStatsAndAppliesBuffsBeforeChannelBoosts() {
        var master = JsonParser.parseString("""
                {"equipment":{"slot":"WEAPON","tag":"SWORD","stats":[{"status":"LUCK"},
                 {"status":"EXPERIENCE_GAIN_RATE"},{"status":"DROP_RATE_INCREASE"}]}}
                """).getAsJsonObject();
        var item = JsonParser.parseString("""
                {"equipmentInstanceId":"%s","itemId":"sword","durabilityMax":100,"durabilityValue":100,
                 "statRolls":[{"status":"LUCK","min":2,"max":6},
                 {"status":"EXPERIENCE_GAIN_RATE","min":10,"max":10},
                 {"status":"DROP_RATE_INCREASE","min":15,"max":25}]}
                """.formatted(UUID.randomUUID())).getAsJsonObject();
        var combat = CharacterCombat.calculate(0, 1, "adventurer", 1, Map.of(), List.of(), Map.of(2, item), ignored -> master);
        assertEquals(Map.of("LUCK", 5d, "EXPERIENCE_GAIN_RATE", 100d), combat.rollExperienceAndLuck(0, () -> .5));
        assertEquals(100d, combat.rollDropRate(0, () -> .5), 0);

        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        var origin = new Pos(4, 70, 4);
        world.loadChunk(origin).join();
        var player = player();
        try {
            player.setInstance(world, origin).join();
            player.setHeldItemSlot((byte) 1);
            assertTrue(SkillBuffs.apply(player, "reward_test", 20, List.of(
                    new SkillBuffs.Modifier("LUCK", SkillBuffs.Operation.FLAT, 7),
                    new SkillBuffs.Modifier("EXPERIENCE_GAIN_RATE", SkillBuffs.Operation.FLAT, 10),
                    new SkillBuffs.Modifier("DROP_RATE_INCREASE", SkillBuffs.Operation.FLAT, 10)), false));
            var rolls = new AtomicInteger();
            var random = new Random(4) {
                @Override public double nextDouble() { return List.of(.5, .2, .8).get(rolls.getAndIncrement()); }
            };
            var rates = FieldDefeatRewards.rates(player, combat, new ChannelBoosts.Rates(1.5, 2), random);
            assertEquals(16d, rates.luck(), 0);
            assertEquals(180d, rates.expPercent(), 0);
            assertEquals(1, rolls.get());
            assertEquals(254d, rates.dropPercent().getAsDouble(), 0);
            assertEquals(266d, rates.dropPercent().getAsDouble(), 0);
            assertEquals(3, rolls.get());
        } finally {
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    @Test
    public void luckReturnsZeroWithoutCombatClampsNegativesAndIncludesSkillBuffs() {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        var player = player();
        try {
            player.setInstance(world, new Pos(4, 70, 4)).join();
            var random = new Random(4);
            var negative = CharacterCombat.calculate(0, 1, "adventurer", 1, Map.of("LUCK", -10d),
                    List.of(), Map.of(), ignored -> null);
            assertEquals(-5d, negative.rollExperienceAndLuck(0, random::nextDouble).get("LUCK"), 0d);
            assertEquals(0d, FieldDefeatRewards.luck(player, negative, random), 0d);
            assertTrue(SkillBuffs.apply(player, "luck_test", 20, List.of(
                    new SkillBuffs.Modifier("LUCK", SkillBuffs.Operation.FLAT, 7)), false));
            assertEquals(0d, FieldDefeatRewards.luck(player, null, random), 0d);
            assertEquals(2d, FieldDefeatRewards.luck(player, negative, random), 0d);
        } finally {
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static Player player() {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture"));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        return player;
    }

    private static Candidate at(UUID instance, double x, double y, double z) {
        return new Candidate(instance, x, y, z, true, false, true);
    }
}
