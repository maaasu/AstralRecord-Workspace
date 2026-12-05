package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.mob.SwordsmanShieldMobFixture;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Before;
import org.junit.Test;

public final class SwordsmanMigrationEffectsTest {
    private static final double ERR = 1e-4;
    private static final Map<String, Double> STATS = Map.of("ATTACK", 4d, "STRENGTH", 0d, "CRITICAL_RATE", 0d,
            "ACCURACY", 100d);
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final List<Taunt> taunts = new ArrayList<>();
    private final List<Double> absorbed = new ArrayList<>();
    private InstanceContainer world;
    private Player player;

    private record Taunt(UUID target, long ticks) {}

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        for (int x = 3; x < 11; x++) {
            for (int z = 2; z < 14; z++) world.setBlock(x, 63, z, Block.STONE);
        }
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "SwordsmanFixture"));
        var spawn = new Pos(5.5, 64, 5.5);
        player.setRespawnPoint(spawn);
        player.setInstance(world, spawn).get(5, TimeUnit.SECONDS);
        player.refreshOnGround(true);
    }

    @Test public void flameRushKeepsTheOriginalVisibleConeTargetsAndBurnsOnSecondHit() throws Exception {
        LivingEntity visible = mob(5.5, 8.1, true);
        LivingEntity hidden = mob(5.5, 10.7, true);
        LivingEntity behind = mob(5.5, 3, true);
        LivingEntity npc = mob(4.9, 8, false);
        world.setBlock(5, 65, 9, Block.STONE);
        world.setBlock(5, 64, 9, Block.STONE);
        assertTrue(SwordsmanMigrationEffects.execute("swordsman_flame_rush", cast("""
                {"damageRatios":[1,2],"secondHitDelayTicks":4,"burningChance":100}
                """)));
        assertEquals(46, visible.getHealth(), ERR);
        assertFalse(SkillConditions.has(visible, SkillConditions.Type.BURNING));
        player.setView(180, 0);
        tick(4);
        assertEquals(38, visible.getHealth(), ERR);
        assertTrue(SkillConditions.has(visible, SkillConditions.Type.BURNING));
        for (var excluded : List.of(hidden, behind, npc)) assertEquals(50, excluded.getHealth(), ERR);
    }

    @Test public void stampRequiresNewSneakPressInFlightAndDealsDamageOnceUponLanding() throws Exception {
        var enemy = mob(5.5, 6.2, true);
        var npc = mob(5.8, 6.3, false);
        var speed = enemy.getAttributeValue(Attribute.MOVEMENT_SPEED);
        player.setSneaking(true);
        assertTrue(SwordsmanMigrationEffects.execute("swordsman_exept_stamp", cast("""
                {"radius":2,"damageRatio":1}
                """)));
        assertEquals(26, player.getVelocity().z(), ERR);
        assertEquals(21, player.getVelocity().y(), ERR);
        player.refreshOnGround(false);
        tick(1);
        assertEquals(21, player.getVelocity().y(), ERR);
        player.setSneaking(false);
        tick(1);
        player.setSneaking(true);
        tick(1);
        assertEquals(-48, player.getVelocity().y(), ERR);
        assertEquals(50, enemy.getHealth(), ERR);
        player.refreshOnGround(true);
        tick(4);
        assertEquals(46, enemy.getHealth(), ERR);
        assertEquals(50, npc.getHealth(), ERR);
        assertTrue(enemy.getAttributeValue(Attribute.MOVEMENT_SPEED) < speed);
    }

    @Test public void naturalLandingAndInvalidatedFlightsNeverAttack() throws Exception {
        var enemy = mob(5.5, 6.2, true);
        assertTrue(SwordsmanMigrationEffects.execute("swordsman_exept_stamp", cast("""
                {"radius":2}
                """)));
        player.refreshOnGround(false);
        tick(1);
        player.refreshOnGround(true);
        tick(2);
        assertEquals(50, enemy.getHealth(), ERR);

        assertTrue(SwordsmanMigrationEffects.execute("swordsman_exept_stamp", cast("""
                {"radius":2}
                """)));
        player.refreshOnGround(false);
        player.setSneaking(true);
        tick(1);
        assertEquals(-48, player.getVelocity().y(), ERR);
        active.set(false);
        player.refreshOnGround(true);
        tick(3);
        assertEquals(50, enemy.getHealth(), ERR);
    }

    @Test public void roarRecastsWithoutOverlappingAndOnlyTauntsVisibleMobs() throws Exception {
        var near = mob(5.5, 8.1, true);
        var far = mob(5.5, 10.5, true);
        mob(4.5, 8, false);
        world.setBlock(5, 65, 9, Block.STONE);
        world.setBlock(5, 64, 9, Block.STONE);
        var settings = """
                {"radius":8,"durationTicks":10,"visualIntervalTicks":2,"tauntIntervalTicks":4,"tauntHoldTicks":5}
                """;
        assertTrue(SwordsmanMigrationEffects.execute("swordsman_challenging_roar", cast(settings)));
        tick(1);
        assertEquals(List.of(new Taunt(near.getUuid(), 5)), taunts);
        assertTrue(SwordsmanMigrationEffects.execute("swordsman_challenging_roar", cast(settings)));
        tick(6);
        assertEquals(List.of(new Taunt(near.getUuid(), 5), new Taunt(near.getUuid(), 5), new Taunt(near.getUuid(), 5)), taunts);
        active.set(false);
        tick(8);
        assertEquals(3, taunts.size());
        assertEquals(50, far.getHealth(), ERR);
    }

    @Test public void shieldDrainNeverConvertsDamageToAnUnshieldedMobIntoShield() throws Exception {
        var enemy = mob(5.5, 8.1, true);
        var behind = mob(5.5, 3, true);
        assertTrue(SwordsmanMigrationEffects.execute("swordsman_shield_drain", cast("""
                {"damageRatio":1,"shieldBreakMultiplier":3}
                """)));
        assertEquals(46, enemy.getHealth(), ERR);
        assertEquals(50, behind.getHealth(), ERR);
        assertTrue(absorbed.isEmpty());
    }

    @Test public void shieldDrainAbsorbsHalfOfTheActualMultipliedShieldDamage() throws Exception {
        var enemy = SwordsmanShieldMobFixture.spawn(world, new Pos(5.5, 64, 8.1), 20);
        assertTrue(SwordsmanMigrationEffects.execute("swordsman_shield_drain", cast("""
                {"damageRatio":1,"shieldBreakMultiplier":3,"shieldAbsorbRatio":0.5}
                """)));
        assertEquals(50, enemy.getHealth(), ERR);
        assertEquals(List.of(6d), absorbed);
        assertEquals(8, enemy.absorbShield(100, 1).shield(), ERR);
    }

    private Cast cast(String settings) {
        var resources = new SkillEffects.Resources() {
            @Override public void taunt(Player owner, LivingEntity target, long duration) {
                taunts.add(new Taunt(target.getUuid(), duration));
            }
            @Override public double recoverShield(Player owner, double amount) {
                absorbed.add(amount);
                return amount;
            }
        };
        Vec feet = player.getPosition().asVec();
        return new Cast(player, world, feet, feet.add(0, player.getEyeHeight(), 0), new Vec(0, 0, 1), new Vec(-1, 0, 0),
                JsonParser.parseString(settings).getAsJsonObject(), STATS, ignored -> {}, ignored -> {}, active::get,
                ignored -> Map.of(), new SkillTargeting(target -> Boolean.TRUE.equals(target.getTag(SkillEffects.HOSTILE))),
                Set.of(), resources, 0, (source, element, point, direction, range, radius) -> null, "SWORD", active::get);
    }

    private LivingEntity mob(double x, double z, boolean hostile) throws Exception {
        var entity = new LivingEntity(EntityType.ZOMBIE);
        entity.getAttribute(Attribute.MAX_HEALTH).setBaseValue(50);
        entity.setHealth(50);
        entity.setTag(SkillEffects.HOSTILE, hostile);
        entity.setInstance(world, new Pos(x, 64, z)).get(5, TimeUnit.SECONDS);
        return entity;
    }

    private void tick(int ticks) {
        for (int i = 0; i < ticks; i++) world.scheduler().processTick();
    }
}
