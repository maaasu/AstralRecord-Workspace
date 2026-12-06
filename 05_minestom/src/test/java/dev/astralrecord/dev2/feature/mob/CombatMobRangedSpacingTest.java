package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class CombatMobRangedSpacingTest {
    @Test public void archerRetreatsAndThenHoldsAtRange() { checkRetreat(NormalAttack.Kind.RANGED); }

    @Test public void mageRetreatsAndThenHoldsAtRange() { checkRetreat(NormalAttack.Kind.MAGIC); }

    @Test public void meleeDoesNotRetreatWhenTargetIsClose() {
        try (var fixture = new Fixture(NormalAttack.Kind.MELEE, 1.6, 1)) {
            fixture.tick(0, 40);
            assertEquals(fixture.origin.x(), fixture.mob.getPosition().x(), .01);
        }
    }

    @Test public void attackReachDoesNotBecomeRetreatDistance() {
        try (var fixture = new Fixture(NormalAttack.Kind.RANGED, 5.5, 2.5, null, 2.5)) {
            fixture.tick(0, 40);
            assertEquals("攻撃は届くが後退不要", fixture.origin.x(), fixture.mob.getPosition().x(), .01);
        }
        try (var fixture = new Fixture(NormalAttack.Kind.MAGIC, 5.5, 2.5, null, 1)) {
            fixture.tick(0, 40);
            assertEquals("最大射程まで逃げず、設定された間合いを取る", 2.5,
                    fixture.target.getPosition().x() - fixture.mob.getPosition().x(), .3);
        }
    }

    @Test public void archerWaitsBetweenPreferredAndActivationRanges() {
        // Wall Archer: preferred 10, active bow 14, with no timed normal attack.
        try (var fixture = new Fixture(NormalAttack.Kind.RANGED, 10, 10,
                new MobProjectileSkill(14, 48, 16, 1, 1.25, .20), 12)) {
            fixture.tick(0, 47);
            assertEquals("詠唱後のクールタイム中も発動範囲内なら詰めない",
                    fixture.origin.x(), fixture.mob.getPosition().x(), .05);
        }
    }

    private static void checkRetreat(NormalAttack.Kind kind) {
        try (var fixture = new Fixture(kind, 5.5, 1)) {
            fixture.tick(0, 40);
            double separation = fixture.target.getPosition().x() - fixture.mob.getPosition().x();
            assertTrue("射程内の近すぎる相手から間合いを取る: " + separation, separation >= 5.0);
            assertTrue("射程を超えて後退しない: " + separation, separation <= 5.5);
            double settled = fixture.mob.getPosition().x();
            fixture.tick(40, 80);
            assertEquals("間合いに達したら停止", settled, fixture.mob.getPosition().x(), .05);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Pos origin = new Pos(6.5, 70, 8.5);
        final Instance world;
        final Player target;
        final CombatMob mob;
        final long now = System.currentTimeMillis();

        Fixture(NormalAttack.Kind kind, double range, double targetX) {
            this(kind, range, range, null, targetX);
        }

        Fixture(NormalAttack.Kind kind, double range, double preferredRange, MobProjectileSkill bow, double targetX) {
            MinecraftServer.init();
            world = MinecraftServer.getInstanceManager().createInstanceContainer();
            world.loadChunk(origin).join();
            world.loadChunk(origin.add(16, 0, 0)).join();
            for (int x = 1; x <= 23; x++) {
                for (int z = 5; z <= 11; z++) {
                    world.setBlock(x, 69, z, Block.GRASS_BLOCK);
                }
            }
            var connection = new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {}
                @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            };
            target = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture"));
            connection.setPlayer(target);
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            target.setInstance(world, origin.add(targetX, 0, 0)).join();
            target.setGameMode(GameMode.ADVENTURE);
            var definition = new MobMaster.Definition("fixture", 1, EntityType.PIG, Component.text("fixture"), 20,
                    CombatDefense.NONE, new MobMaster.Behavior(14, 18, 18, false, 100),
                    new MobMaster.Offense(kind, 0, 0, 0, 1, range, 0, preferredRange),
                    java.util.Map.of(), "fixture", bow);
            var field = new MobMaster.FieldDefinition(definition, "ENEMY", 0, new JsonObject(),
                    new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
            mob = new CombatMob(field, origin, ignored -> true, ignored -> CombatDefense.NONE);
            mob.setInstance(world, origin).join();
            mob.setTarget(target);
        }

        void tick(int first, int limit) {
            for (int tick = first; tick < limit; tick++) mob.tick(now + tick * 50L);
        }

        @Override
        public void close() {
            mob.remove();
            target.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
