package dev.astralrecord.dev2.feature.skill;

import static dev.astralrecord.dev2.feature.skill.SkillCasting.Result.ACCEPTED;
import static dev.astralrecord.dev2.feature.skill.SkillCasting.Result.BUSY;
import static dev.astralrecord.dev2.feature.skill.SkillCasting.Result.CANCELLED;
import static dev.astralrecord.dev2.feature.skill.SkillCasting.Result.FAILED;
import static dev.astralrecord.dev2.feature.skill.SkillCasting.Result.NO_MANA;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Execution;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SkillCastingTest {
    private static final Map<String, Double> STATS = Map.of("MAX_MANA", 10d, "MAX_ENERGY", 100d);

    @Test public void vitalsReportTheSameCurrentAndMaximumResourcesUsedByCasting() {
        var cast = new SkillCasting();
        assertNull(cast.vitals());
        cast.tick(player(), STATS, null);
        cast.consume(Map.of(Resource.MANA, 4d, Resource.ENERGY, 30d));
        assertEquals(new SkillCasting.Vitals(6, 10, 70, 100), cast.vitals());
    }

    @Test public void npcRestoresManaEnergyAndOnlyAvailableNormalShield() {
        var cast = new SkillCasting();
        org.junit.Assert.assertFalse(cast.refillFromNpc());
        var player = player();
        var shieldStats = Map.of("MAX_MANA", 10d, "MAX_ENERGY", 100d, "MAX_SHIELD", 20d);
        cast.tick(player, shieldStats, null);
        cast.consume(Map.of(Resource.MANA, 6d, Resource.ENERGY, 40d));
        cast.shieldDamage(15d);
        cast.grantTemporaryShield(7d, 100);
        org.junit.Assert.assertTrue(cast.refillFromNpc());
        assertEquals(new SkillCasting.Vitals(10, 10, 100, 100), cast.vitals());
        assertEquals(27d, cast.currentShield(), 0d);

        var withoutShield = new SkillCasting();
        withoutShield.tick(player, STATS, null);
        org.junit.Assert.assertTrue(withoutShield.refillFromNpc());
        assertEquals(0d, withoutShield.currentShield(), 0d);
    }

    @Test public void naturalHealthRegenUsesThePaperPeriodMultipliersAndHealingBlock() {
        var player = player();
        player.setHealth(10f);
        var cast = new SkillCasting();
        var stats = Map.of("MAX_MANA", 10d, "MAX_ENERGY", 100d, "HP_REGEN", 5d,
                "SUPPORT_POWER", 10d, "HEALING_INCREASE", 20d);
        for (int i = 0; i < 19; i++) cast.tick(player, stats, null);
        assertEquals(10d, player.getHealth(), 1e-5);
        cast.tick(player, stats, null);
        assertEquals(11.32d, player.getHealth(), 1e-5);

        player.setTag(dev.astralrecord.dev2.feature.skill.effect.SkillEffects.HEALING_BLOCKED, true);
        for (int i = 0; i < 20; i++) cast.tick(player, stats, null);
        assertEquals(11.32d, player.getHealth(), 1e-5);

        player.removeTag(dev.astralrecord.dev2.feature.skill.effect.SkillEffects.HEALING_BLOCKED);
        double maxHp = player.getAttributeValue(Attribute.MAX_HEALTH);
        player.setHealth((float) (maxHp - 0.1d));
        for (int i = 0; i < 20; i++) cast.tick(player, stats, null);
        assertEquals(maxHp, player.getHealth(), 1e-5);
    }

    @Test public void naturalManaAndEnergyRegenUsesNonnegativeSupportPowerBeforeCapping() {
        var player = player();
        var cast = new SkillCasting();
        var stats = new java.util.HashMap<>(Map.of("MAX_MANA", 10d, "MAX_ENERGY", 100d,
                "MP_REGEN", 5d, "ENERGY_REGEN", 5d, "SUPPORT_POWER", 100d));
        cast.tick(player, stats, null);
        cast.consume(Map.of(Resource.MANA, 6d, Resource.ENERGY, 20d));
        for (int i = 0; i < 19; i++) cast.tick(player, stats, null);
        assertEquals(new SkillCasting.Vitals(6, 10, 82, 100), cast.vitals());
        stats.put("SUPPORT_POWER", -50d);
        for (int i = 0; i < 20; i++) cast.tick(player, stats, null);
        assertEquals(new SkillCasting.Vitals(7, 10, 83, 100), cast.vitals());
        stats.put("SUPPORT_POWER", 1000d);
        for (int i = 0; i < 40; i++) cast.tick(player, stats, null);
        assertEquals(new SkillCasting.Vitals(10, 10, 100, 100), cast.vitals());
    }

    @Test public void litCampfireBoostsHealthAndEnergyButNotMana() {
        var player = player();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new net.minestom.server.coordinate.Pos(0.5, 40.5, 0.5);
        var campfire = net.minestom.server.instance.block.Block.CAMPFIRE.withProperty("lit", "true");
        world.loadChunk(origin).join();
        player.setInstance(world, origin).join();
        world.setBlock(6, 40, 0, campfire);
        try {
            var cast = new SkillCasting();
            var stats = Map.of("MAX_MANA", 10d, "MAX_ENERGY", 100d,
                    "HP_REGEN", 5d, "MP_REGEN", 5d, "ENERGY_REGEN", 5d);
            player.setHealth(10f);
            cast.tick(player, stats, null);
            cast.consume(Map.of(Resource.MANA, 8d, Resource.ENERGY, 20d));
            for (int i = 0; i < 19; i++) cast.tick(player, stats, null);
            assertEquals(15d, player.getHealth(), 1e-5);
            assertEquals(new SkillCasting.Vitals(3, 10, 85, 100), cast.vitals());

            var supported = new java.util.HashMap<>(stats);
            supported.put("SUPPORT_POWER", 100d);
            for (int i = 0; i < 20; i++) cast.tick(player, supported, null);
            assertEquals(new SkillCasting.Vitals(5, 10, 95, 100), cast.vitals());
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    @Test public void campfireRecoveryUsesThePackSoundOnlyWhenReadyAndRateLimitsIt() {
        var sounds = new ArrayList<net.minestom.server.network.packet.server.play.SoundEffectPacket>();
        var player = player(packet -> {
            if (packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket sound
                    && sound.soundEvent().key().asString().equals("astralrecord:campfire.recover")) sounds.add(sound);
        });
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new net.minestom.server.coordinate.Pos(0.5, 40.5, 0.5);
        world.loadChunk(origin).join();
        player.setInstance(world, origin).join();
        world.setBlock(1, 40, 0, net.minestom.server.instance.block.Block.CAMPFIRE.withProperty("lit", "true"));
        try {
            var enabled = new java.util.concurrent.atomic.AtomicBoolean(false);
            var cast = new SkillCasting(ignored -> 1d, ignored -> enabled.get());
            var stats = Map.of("MAX_MANA", 10d, "MAX_ENERGY", 100d, "HP_REGEN", 5d);
            for (int second = 0; second < 6; second++) {
                enabled.set(second > 0);
                player.setHealth(5f);
                for (int i = 0; i < 20; i++) cast.tick(player, stats, null);
                assertEquals(10d, player.getHealth(), 1e-5);
                assertEquals(second == 0 ? 0 : second < 5 ? 1 : 2, sounds.size());
            }
            assertEquals(0.15f, sounds.getFirst().volume(), 1e-6);
            assertEquals(net.kyori.adventure.sound.Sound.Source.PLAYER, sounds.getFirst().source());
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    @Test public void campfireSearchRequiresLitStateAndDoesNotLoadNearbyChunks() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new net.minestom.server.coordinate.Pos(0.5, 40.5, 0.5);
        world.loadChunk(origin).join();
        try {
            var campfire = net.minestom.server.instance.block.Block.CAMPFIRE;
            var soul = net.minestom.server.instance.block.Block.SOUL_CAMPFIRE;
            world.setBlock(6, 40, 0, campfire.withProperty("lit", "false"));
            world.setBlock(7, 40, 0, soul.withProperty("lit", "true"));
            assertNull(world.getChunk(-1, 0));
            org.junit.Assert.assertFalse(CampfireRecovery.litNearby(world, origin));
            assertNull(world.getChunk(-1, 0));
            world.setBlock(6, 40, 0, soul.withProperty("lit", "true"));
            org.junit.Assert.assertTrue(CampfireRecovery.litNearby(world, origin));
            org.junit.Assert.assertFalse(CampfireRecovery.litNearby(world, origin.withY(41.5)));
            world.loadChunk(-1, 0).join();
            world.setBlock(-1, 40, 0, campfire.withProperty("lit", "true"));
            org.junit.Assert.assertTrue(CampfireRecovery.litNearby(world, origin));
        } finally {
            manager.unregisterInstance(world);
        }
    }

    @Test public void delayedCastSpendsOnceAndUsesExecutorCooldown() {
        Player player = player();
        var cast = new SkillCasting();
        var skill = skill("""
                {"id":"one","implementationId":"one","cooldownId":"shared","castTimeTicks":2,
                 "cooldownTicks":10,"resourceCost":7}
                """);
        var resolved = resolve(skill);
        var results = new ArrayList<SkillCasting.Result>();
        var executed = new AtomicInteger();
        cast.tick(player, STATS, null);
        double speed = player.getAttributeValue(Attribute.MOVEMENT_SPEED);
        assertEquals(ACCEPTED, cast.start(player, skill, resolved, STATS, () -> true, () -> {
            executed.incrementAndGet();
            return new Execution(true, 1);
        }, results::add));
        assertEquals(speed * 0.5, player.getAttributeValue(Attribute.MOVEMENT_SPEED), 1e-6);
        assertEquals(BUSY, cast.preview("shared", resolved, STATS));
        cast.tick(player, STATS, null);
        assertEquals(0, executed.get());
        cast.tick(player, STATS, null);
        assertEquals(List.of(ACCEPTED), results);
        assertEquals(1, cast.remaining("shared"));
        assertEquals(new SkillCasting.CooldownProgress(1, 1), cast.cooldownProgress("shared"));
        assertEquals(speed, player.getAttributeValue(Attribute.MOVEMENT_SPEED), 1e-6);
        cast.tick(player, STATS, null);
        assertEquals(new SkillCasting.CooldownProgress(0, 0), cast.cooldownProgress("shared"));
        assertEquals(NO_MANA, cast.preview("shared", resolved, STATS));
        assertEquals(1, executed.get());
    }

    @Test public void cancellationAndFailedEffectKeepResourcesAndClearMovementModifier() {
        Player player = player();
        var cast = new SkillCasting();
        var skill = skill("""
                {"id":"two","implementationId":"two","castTimeTicks":1,"cooldownTicks":20,"resourceCost":10}
                """);
        var resolved = resolve(skill);
        var results = new ArrayList<SkillCasting.Result>();
        var executes = new AtomicInteger();
        cast.tick(player, STATS, null);
        assertEquals(ACCEPTED, cast.start(player, skill, resolved, STATS, () -> true, () -> {
            executes.incrementAndGet();
            return new Execution(true, 0);
        }, results::add));
        cast.close(player);
        cast.tick(player, STATS, null);
        assertEquals(0, executes.get());
        assertEquals(List.of(CANCELLED), results);

        assertEquals(ACCEPTED, cast.start(player, skill, resolved, STATS, () -> true,
                () -> new Execution(false, 0), results::add));
        cast.tick(player, STATS, null);
        assertEquals(List.of(CANCELLED, FAILED), results);
        assertEquals(0, cast.remaining("two"));
        assertEquals(ACCEPTED, cast.preview("two", resolved, STATS));
    }

    @Test public void accumulatedLevelsAndEquippedSigilsResolveBothResourceCosts() {
        var skill = skill("""
                {"id":"three","implementationId":"three","resourceType":"ENERGY","manaCost":3,
                 "resourceCost":8,"cooldownTicks":30,"castTimeTicks":20,"allowedSigilIds":["a","b"],
                 "params":{"ratio":[1,2]},"sigilSlotsByLevel":[{"level":2,"slots":2}],
                 "levels":[{"level":2,"resourceCostDelta":-2,"cooldownTicksDelta":-4,
                     "paramDeltas":{"ratio[1]":0.5},"statusModifiers":[{"status":"SKILL_DAMAGE_INCREASE","value":5}]}]}
                """);
        var learned = new CharacterState.Skill("three", 2, UUID.randomUUID(), 1, List.of(
                new CharacterState.Sigil(UUID.randomUUID(), "a", "time", 0),
                new CharacterState.Sigil(UUID.randomUUID(), "b", "time", 1)));
        var resolved = skill.resolve(learned, ignored -> JsonParser.parseString("""
                {"sigil":{"equipGroupId":"time","modifiers":[{"status":"COOLDOWN_REDUCTION","value":5}]}}
                """).getAsJsonObject());
        assertEquals(Set.of("a"), resolved.sigils());
        assertEquals(26, resolved.cooldownTicks());
        assertEquals(2.5, resolved.params().getAsJsonArray("ratio").get(1).getAsDouble(), 0);
        assertEquals(Map.of(Resource.MANA, 6d, Resource.ENERGY, 12d), resolved.costs());
        assertEquals(Map.of("SKILL_DAMAGE_INCREASE", 5d, "COOLDOWN_REDUCTION", 5d), resolved.bonuses());
        assertEquals(Map.of(Resource.MANA, 3d, Resource.ENERGY, 9d),
                SkillCasting.costs(resolved, Map.of("MANA_COST_REDUCTION", 50d, "ENERGY_COST_REDUCTION", 25d)));
    }

    private static SkillDefinition skill(String raw) { return new SkillDefinition(JsonParser.parseString(raw).getAsJsonObject()); }

    private static SkillDefinition.Resolved resolve(SkillDefinition skill) {
        return skill.resolve(new CharacterState.Skill(skill.id(), 1), id -> null);
    }

    private static Player player() {
        return player(packet -> {});
    }

    private static Player player(java.util.function.Consumer<SendablePacket> capture) {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { capture.accept(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), "CastTest"));
    }
}
