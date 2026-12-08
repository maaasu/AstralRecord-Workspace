package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class MorgrasSlamFightTest {
    @Test public void blockedRetreatDefersThenOneVisibleHitLeavesWallAndOtherInstanceUntouched() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world = process.instance().createInstanceContainer();
            var elsewhere = process.instance().createInstanceContainer();
            var at = new Pos(6.5, 64, 6.5);
            world.loadChunk(at).join();
            elsewhere.loadChunk(at).join();
            for (int x = 1; x < 15; x++) for (int z = 1; z < 15; z++) world.setBlock(x, 63, z, Block.STONE);
            var hit = new Viewer("MorgrasFront");
            var wall = new Viewer("MorgrasWall");
            var foreign = new Viewer("MorgrasElsewhere");
            hit.player.setInstance(world, at.add(1.1, 0, 0)).join();
            wall.player.setInstance(world, at.add(2.1, 0, 0)).join();
            foreign.player.setInstance(elsewhere, at.add(1.1, 0, 0)).join();
            var master = JsonParser.parseString("""
                    {"id":"morgras","category":"BOSS","entityType":"ZOMBIE","name":"Moss",
                     "baseStats":[{"status":"MAX_HEALTH","value":1000},{"status":"ATTACK","value":12},
                                  {"status":"ACCURACY","value":1000},{"status":"CRITICAL_RATE","value":0}]}
                    """).getAsJsonObject();
            var boss = CombatMob.challenge(master, 5, at, ignored -> true, ignored -> CombatDefense.NONE,
                    null, 1, 1, 0, 0);
            boss.setInstance(world, at).join();
            var players = List.of(hit.player, wall.player, foreign.player);
            var fight = new MorgrasSlamFight(boss, world, UUID.randomUUID(), new MorgrasSlamBinding(14,140),
                    () -> true, () -> players, player -> true, point -> true, player -> Map.of());
            hit.player.setTag(SkillEffects.MOVEMENT_BLOCKED, true);
            assertFalse(fight.tryBegin(hit.player, 0));
            hit.player.removeTag(SkillEffects.MOVEMENT_BLOCKED);
            assertFalse(fight.tryBegin(hit.player, 9));
            float health = hit.player.getHealth(), behindWallBefore = wall.player.getHealth(), foreignBefore = foreign.player.getHealth();
            assertTrue(fight.tryBegin(hit.player, 10));
            assertEquals(1, fight.motion(10));
            assertTrue(fight.tick(39));
            assertEquals(health, hit.player.getHealth(), 0);
            world.setBlock(8, 64, 6, Block.STONE);
            assertTrue(fight.tick(40));
            assertEquals(2, fight.motion(40));
            assertTrue(hit.player.getHealth() < health);
            assertEquals(behindWallBefore, wall.player.getHealth(), 0);
            assertEquals(foreignBefore, foreign.player.getHealth(), 0);
            float once = hit.player.getHealth();
            assertFalse(fight.tick(40));
            assertEquals(once, hit.player.getHealth(), 0);
            assertTrue(hit.packets.stream().anyMatch(ParticlePacket.class::isInstance));
            assertFalse(foreign.packets.stream().anyMatch(ParticlePacket.class::isInstance));
            boss.remove();
            players.forEach(Player::remove);
        } finally {
            process.stop();
        }
    }

    @Test public void rootLaneCanStartOutsideSlamRangeAndStopsAtTheWarnedWall() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world = process.instance().createInstanceContainer();
            var at = new Pos(6.5, 64, 6.5);
            world.loadChunk(at).join();
            for (int x = 1; x < 16; x++) for (int z = 1; z < 16; z++) world.setBlock(x, 63, z, Block.STONE);
            world.setBlock(12, 64, 6, Block.STONE);
            var beforeWall = new Viewer("RootLaneFront");
            var afterWall = new Viewer("RootLaneBack");
            beforeWall.player.setInstance(world, at.add(4, 0, 0)).join();
            afterWall.player.setInstance(world, at.add(7, 0, 0)).join();
            var master = JsonParser.parseString("""
                    {"id":"morgras","category":"BOSS","entityType":"ZOMBIE","name":"Moss",
                     "baseStats":[{"status":"MAX_HEALTH","value":1000},{"status":"ATTACK","value":12},
                                  {"status":"ACCURACY","value":1000},{"status":"CRITICAL_RATE","value":0}]}
                    """).getAsJsonObject();
            var boss = CombatMob.challenge(master, 5, at, ignored -> true, ignored -> CombatDefense.NONE,
                    null, 1, 1, 0, 0);
            boss.setInstance(world, at).join();
            var players = List.of(beforeWall.player, afterWall.player);
            var fight = new MorgrasSlamFight(boss, world, UUID.randomUUID(), new MorgrasSlamBinding(14,140),
                    () -> true, () -> players, player -> true, point -> true, player -> Map.of());
            fight.enableRootLane(new MorgrasSlamBinding(14,125));
            assertFalse(fight.tryBegin(afterWall.player, 0));
            assertTrue(fight.tryBegin(beforeWall.player, 0));
            var hit = beforeWall.player;
            var blocked = afterWall.player;
            float before = hit.getHealth(), behind = blocked.getHealth();
            assertTrue(fight.tick(24));
            assertEquals(before, hit.getHealth(), 0);
            assertTrue(fight.tick(25));
            assertTrue(hit.getHealth() < before);
            assertEquals(behind, blocked.getHealth(), 0);
            var reach = dev.astralrecord.dev2.feature.skill.effect.MorgrasSlamDamage.laneClearDistance(
                    world, at, new net.minestom.server.coordinate.Vec(1,0,0), 14);
            assertTrue("fixed wall at 5.5m, got " + reach, reach > 5.3 && reach <= 5.5);
            fight.close();
            boss.remove();
            players.forEach(Player::remove);
        } finally { process.stop(); }
    }

    @Test public void briarShrinksForBlockedTargetAndQuakeStartsAtHalfHealth() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world = process.instance().createInstanceContainer();
            var at = new Pos(7.5, 64, 7.5);
            world.loadChunk(at).join();
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) world.setBlock(x, 63, z, Block.STONE);
            var front = new Viewer("MorgrasRing");
            front.player.setInstance(world, at.add(4, 0, 0)).join();
            var master = JsonParser.parseString("""
                    {"id":"morgras","category":"BOSS","entityType":"ZOMBIE","name":"Moss",
                     "baseStats":[{"status":"MAX_HEALTH","value":1000},{"status":"ATTACK","value":12},
                                  {"status":"ACCURACY","value":1000},{"status":"CRITICAL_RATE","value":0}]}
                    """).getAsJsonObject();
            var boss = CombatMob.challenge(master, 5, at, ignored -> true, ignored -> CombatDefense.NONE,
                    null, 1, 1, 0, 0);
            boss.setInstance(world, at).join();
            var players = List.of(front.player);
            var briar = new MorgrasSlamFight(boss, world, UUID.randomUUID(),new MorgrasSlamBinding(.1,140),
                    () -> true, () -> players, p -> true, p -> true, p -> Map.of());
            briar.enableRings(new MorgrasSlamBinding(14,155),null);
            front.player.setTag(SkillEffects.MOVEMENT_BLOCKED,true);
            assertTrue(briar.tryBegin(front.player,0));
            assertEquals(3,briar.motion(0));
            float before = front.player.getHealth();
            assertTrue(briar.tick(30));
            assertEquals(before,front.player.getHealth(),0);
            assertEquals(0,briar.motion(30));
            front.player.removeTag(SkillEffects.MOVEMENT_BLOCKED);
            assertFalse(briar.tryBegin(front.player,154));
            assertTrue(briar.tryBegin(front.player,155));
            assertTrue(briar.tick(185));
            assertTrue(front.player.getHealth() < before);
            briar.close();

            var quakeTarget = new Viewer("MorgrasQuake");
            quakeTarget.player.setInstance(world, at.add(2,0,0)).join();
            var quake = new MorgrasSlamFight(boss,world,UUID.randomUUID(),new MorgrasSlamBinding(.1,140),
                    () -> true, () -> List.of(quakeTarget.player), p -> true, p -> true, p -> Map.of());
            quake.enableRings(null,new MorgrasSlamBinding(14,300));
            float visible = (float)boss.getAttributeValue(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH);
            boss.setHealth(visible * .51f);
            assertFalse(quake.tryBegin(quakeTarget.player,200));
            boss.setHealth(visible * .50f);
            assertTrue("hp=" + boss.healthRatio() + ", dead=" + quakeTarget.player.isDead(),
                    quake.tryBegin(quakeTarget.player,201));
            assertEquals(1,quake.motion(201));
            float quakeBefore = quakeTarget.player.getHealth();
            assertTrue(quake.tick(240));
            assertEquals(quakeBefore,quakeTarget.player.getHealth(),0);
            assertTrue(quake.tick(241));
            assertTrue(quakeTarget.player.getHealth() < quakeBefore);
            quakeTarget.player.remove();
            quake.close();
            boss.remove();
            players.forEach(Player::remove);
        } finally { process.stop(); }
    }

    @Test public void sporeStaysOnTheFloorWhileItsOriginalAirborneTargetLeaves() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world = process.instance().createInstanceContainer();
            var at = new Pos(7.5,64,7.5);
            world.loadChunk(at).join();
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) world.setBlock(x,63,z,Block.STONE);
            var airborne = new Viewer("SporeAir");
            var remaining = new Viewer("SporeFloor");
            airborne.player.setInstance(world,at.add(6.0,1,0)).join();
            remaining.player.setInstance(world,at.add(6.5,0,0)).join();
            remaining.player.getAttribute(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH).setBaseValue(1024);
            remaining.player.setHealth(1000);
            var master = JsonParser.parseString("""
                    {"id":"morgras","category":"BOSS","entityType":"ZOMBIE","name":"Moss",
                     "baseStats":[{"status":"MAX_HEALTH","value":1000},{"status":"ATTACK","value":12},
                                  {"status":"SPELL_POWER","value":15},{"status":"ACCURACY","value":1000},
                                  {"status":"CRITICAL_RATE","value":0}]}
                    """).getAsJsonObject();
            var boss = CombatMob.challenge(master,5,at,ignored -> true, ignored -> CombatDefense.NONE,
                    null,1,1,0,0);
            boss.setInstance(world,at).join();
            var members = List.of(airborne.player,remaining.player);
            var fight = new MorgrasSlamFight(boss,world,UUID.randomUUID(),new MorgrasSlamBinding(.1,140),
                    () -> true, () -> members, p -> true, p -> true, p -> Map.of());
            fight.enableSpore(new MorgrasSlamBinding(12,200));
            assertTrue(fight.tryBegin(airborne.player,0));
            assertEquals(3,fight.motion(0));
            airborne.player.teleport(at.add(1,0,0)).join();
            float escaped = airborne.player.getHealth(), stillInside = remaining.player.getHealth();
            assertTrue(fight.tick(29));
            assertEquals(stillInside,remaining.player.getHealth(),0);
            assertTrue(fight.tick(30));
            assertEquals(escaped,airborne.player.getHealth(),0);
            assertTrue(remaining.player.getHealth() < stillInside);
            assertEquals(0,fight.motion(30));
            assertFalse(remaining.player.isDead());
            assertEquals(0,remaining.player.getVelocity().lengthSquared(),0);
            fight.close();
            boss.remove();
            members.forEach(Player::remove);
        } finally { process.stop(); }
    }

    private static final class Viewer extends PlayerConnection {
        final Player player;
        final ArrayList<SendablePacket> packets = new ArrayList<>();
        Viewer(String name) {
            player = new Player(this, new GameProfile(UUID.randomUUID(), name));
            setPlayer(player);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
    }
}
