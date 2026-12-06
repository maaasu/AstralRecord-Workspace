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

public final class CombatMobNavigationTest {
    @Test
    public void resumesPursuitWithinFourTicksWhenTargetStepsOutsideAttackRange() {
        try (var fixture = new Fixture(null, 0, 3)) {
            var mob = fixture.mob;
            var target = fixture.target;
            long now = System.currentTimeMillis();
            int tick = 0;
            for (; tick < 15 && mob.getPosition().distance(target.getPosition()) > 1.6; tick++) {
                mob.tick(now + tick * 50L);
            }
            assertTrue("先に攻撃距離まで追跡する", mob.getPosition().distance(target.getPosition()) <= 1.6);
            double stoppedAt = mob.getPosition().x();
            target.teleport(fixture.origin.add(5, 0, 0)).join();
            for (int last = tick + 4; tick < last; tick++) mob.tick(now + tick * 50L);
            assertTrue("旧ルートの20tick待ちを引き継がない", mob.getPosition().x() >= stoppedAt + .1);
        }
    }

    @Test
    public void usesLowHopToCrossBottomSlab() {
        checkTrajectory(Block.STONE_SLAB.withProperty("type", "bottom"), .5, .9);
    }

    @Test
    public void jumpsFullBlockWithoutExcessHeight() {
        checkTrajectory(Block.STONE, 1, 1.30);
    }

    private static void checkTrajectory(Block obstacle, double rise, double maxRise) {
        try (var fixture = new Fixture(obstacle, rise, 5)) {
            long now = System.currentTimeMillis();
            double maxY = fixture.origin.y();
            for (int tick = 0; tick < 80; tick++) {
                fixture.mob.tick(now + tick * 50L);
                maxY = Math.max(maxY, fixture.mob.getPosition().y());
            }
            assertTrue("段差を踏破する", fixture.mob.getPosition().x() > 9);
            assertEquals("上の地面に着地する", fixture.origin.y() + rise, fixture.mob.getPosition().y(), .001);
            assertTrue("段差を超えて必要以上に上昇しない: " + (maxY - fixture.origin.y()),
                    maxY - fixture.origin.y() <= maxRise);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Pos origin = new Pos(6.5, 70, 8.5);
        final Instance world;
        final Player target;
        final CombatMob mob;

        Fixture(Block obstacle, double rise, double targetX) {
            MinecraftServer.init();
            world = MinecraftServer.getInstanceManager().createInstanceContainer();
            world.loadChunk(origin).join();
            for (int x = 2; x <= 13; x++) {
                for (int z = 5; z <= 11; z++) {
                    world.setBlock(x, 69, z, Block.GRASS_BLOCK);
                    if (x >= 8 && obstacle != null) world.setBlock(x, 70, z, obstacle);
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
            target.setInstance(world, origin.add(targetX, rise, 0)).join();
            target.setGameMode(GameMode.ADVENTURE);
            var definition = new MobMaster.Definition("fixture", 1, EntityType.PIG, Component.text("fixture"), 20,
                    CombatDefense.NONE, new MobMaster.Behavior(10, 14, 16, false, 100),
                    new MobMaster.Offense(NormalAttack.Kind.MELEE, 0, 0, 0, 1, 1.6, 0));
            var field = new MobMaster.FieldDefinition(definition, "ENEMY", 0, new JsonObject(),
                    new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
            mob = new CombatMob(field, origin, ignored -> true, ignored -> CombatDefense.NONE);
            mob.setInstance(world, origin).join();
            mob.setTarget(target);
        }

        @Override
        public void close() {
            mob.remove();
            target.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
