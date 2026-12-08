package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class CombatMobNavigationTest {
    @Test
    public void aggroDoesNotCheckSessionsForPlayersOutsideTheSearchRadius() {
        var checked = new AtomicInteger();
        try (var fixture = new Fixture(null, 6, 8, 1.6, 16, player -> {
            checked.incrementAndGet();
            return true;
        })) {
            // (8, 6, 0) is exactly 10 blocks away. Same X/Z as the mob but too high is out of range.
            fixture.addPlayer("above", fixture.origin.add(0, 11, 0));
            for (int i = 0; i < 32; i++) fixture.addPlayer("distant" + i, fixture.origin.add(64, 0, 0));
            fixture.mob.setTarget(null);

            findAggro(fixture.mob);

            assertSame(fixture.target, fixture.mob.getTarget());
            assertEquals("範囲外の33人のセッションを確認しない", 1, checked.get());
        }
    }

    @Test
    public void aggroRetainsSourceOrderOnTiesAndSkipsIneligiblePlayers() {
        try (var fixture = new Fixture(null, 0, 4, 1.6, 16, player -> !player.getUsername().equals("blocked"))) {
            var tied = fixture.addPlayer("tied", fixture.origin.add(0, 0, 4));
            var spectator = fixture.addPlayer("spectator", fixture.origin.add(1, 0, 0));
            spectator.setGameMode(GameMode.SPECTATOR);
            fixture.addPlayer("blocked", fixture.origin.add(0, 0, 1));
            var first = fixture.world.getPlayers().stream()
                    .filter(player -> player == tied || player == fixture.target).findFirst().orElseThrow();
            fixture.mob.setTarget(null);

            findAggro(fixture.mob);

            assertSame(first, fixture.mob.getTarget());
        }
    }

    private static void findAggro(CombatMob mob) {
        long now = System.currentTimeMillis();
        for (int tick = 0; tick < 10 && mob.getTarget() == null; tick++) mob.tick(now + tick * 50L);
    }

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
    public void resumesPursuitBeforeNormalPathCooldownWhenTargetMovesAwayMidRoute() {
        try (var fixture = new Fixture(null, 0, 2.1)) {
            var mob = fixture.mob;
            long now = System.currentTimeMillis();
            mob.tick(now);
            assertNotNull("最初の追跡経路がある", mob.getNavigator().getGoalPosition());
            fixture.target.teleport(fixture.origin.add(5, 0, 0)).join();
            for (int tick = 1; tick <= 12; tick++) mob.tick(now + tick * 50L);
            assertTrue("旧経路の終点で通常の再探索まで停止しない: " + mob.getPosition().x(),
                    mob.getPosition().x() >= fixture.origin.x() + 2.0);
        }
    }

    @Test
    public void spreadsOnlyTheFirstObstructedPathAcrossTenTicks() {
        try (var fixture = new Fixture(null, 0, 5)) {
            for (int y = 70; y <= 72; y++) fixture.world.setBlock(8, y, 8, Block.STONE);
            var mobs = new ArrayList<CombatMob>();
            try {
                for (int i = 0; i < 10; i++) mobs.add(fixture.addMob(1.6, 16, ignored -> true));
                var starts = new java.util.HashSet<Integer>();
                long now = System.currentTimeMillis();
                for (var mob : mobs) {
                    assertTrue(!mob.hasLineOfSight(fixture.target));
                    int start = Math.floorMod(mob.getEntityId(), 10);
                    starts.add(start);
                    for (int tick = 0; tick <= start; tick++) {
                        mob.tick(now + tick * 50L);
                        assertSame("経路待ちでも標的はそのまま", fixture.target, mob.getTarget());
                        if (tick < start) assertNull("自分の開始時刻までは経路を作らない", mob.getNavigator().getGoalPosition());
                        else assertNotNull("開始時刻に経路を作る", mob.getNavigator().getGoalPosition());
                    }
                }
                assertTrue("同じtickで標的を取っても開始時刻が分散する", starts.size() > 1);
            } finally {
                mobs.forEach(CombatMob::remove);
            }
        }
    }

    @Test
    public void unobstructedPursuitIgnoresItsAssignedStartOffset() {
        try (var fixture = new Fixture(null, 0, 5)) {
            var mobs = new ArrayList<CombatMob>();
            try {
                long now = System.currentTimeMillis();
                for (int i = 0; i < 10; i++) mobs.add(fixture.addMob(1.6, 16, ignored -> true));
                assertTrue(mobs.stream().anyMatch(mob -> Math.floorMod(mob.getEntityId(), 10) > 0));
                for (var mob : mobs) {
                    assertTrue(mob.hasLineOfSight(fixture.target));
                    mob.tick(now);
                    assertSame(fixture.target, mob.getTarget());
                    assertNotNull("直視できる標的への経路は初回tickで作る", mob.getNavigator().getGoalPosition());
                }
            } finally {
                mobs.forEach(CombatMob::remove);
            }
        }
    }

    @Test
    public void takesAPathAroundCoverEvenInsideNormalStoppingDistance() {
        try (var fixture = new Fixture(null, 0, 2, 3)) {
            for (int y = 70; y <= 72; y++) fixture.world.setBlock(7, y, 8, Block.STONE);
            var mob = fixture.mob;
            var target = fixture.target;
            assertTrue(mob.getPosition().distance(target.getPosition()) < 2.25);
            assertTrue("fixtures must start behind cover", !mob.hasLineOfSight(target));
            long now = System.currentTimeMillis();
            for (int tick = 0; tick < 100 && !mob.hasLineOfSight(target); tick++) mob.tick(now + tick * 50L);
            assertTrue("mob should go around the wall, not stop by straight-line distance", mob.hasLineOfSight(target));
        }
    }

    @Test
    public void keepsAUsablePathWhileReturningToTheSameHome() {
        try (var fixture = new Fixture(null, 0, 3)) {
            var mob = fixture.mob;
            fixture.target.setGameMode(GameMode.SPECTATOR);
            mob.teleport(fixture.origin.add(6, 0, 0)).join();
            mob.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(.06);
            long now = System.currentTimeMillis();
            for (int i = 0; i < 4; i++) mob.tick(now + i * 50L);
            var path = mob.getNavigator().getNodes();
            assertNotNull(path);
            double started = mob.getPosition().x();
            for (int i = 4; i < 26; i++) mob.tick(now + i * 50L);
            assertTrue(mob.getPosition().x() < started);
            assertTrue(mob.getPosition().distance(fixture.origin) > 1);
            assertSame("まだ歩ける帰還経路を作り直さない", path, mob.getNavigator().getNodes());
        }
    }

    @Test
    public void returnsToSpawnAfterALargeFallWithoutResettingHealth() {
        try (var fixture = new Fixture(null, 0, 3)) {
            fixture.target.setGameMode(GameMode.SPECTATOR);
            var mob = fixture.mob;
            var pit = fixture.origin.add(2, -9, 0);
            fixture.world.setBlock(pit.add(0, -1, 0), Block.STONE);
            mob.teleport(pit).join();
            mob.setHealth(8);
            mob.tick(System.currentTimeMillis());
            assertTrue("旧版と同じく高低差が8を超えたら出現地点に戻す", mob.getPosition().samePoint(fixture.origin));
            assertEquals(8f, mob.getHealth(), .001);
        }
    }

    @Test
    public void doesNotTeleportWithinTheOldVerticalLeashLimit() {
        try (var fixture = new Fixture(null, 0, 3)) {
            fixture.target.setGameMode(GameMode.SPECTATOR);
            var mob = fixture.mob;
            var floor = fixture.origin.add(2, -8, 0);
            fixture.world.setBlock(floor.add(0, -1, 0), Block.STONE);
            mob.teleport(floor).join();
            mob.tick(System.currentTimeMillis());
            assertTrue("高低差8までは通常移動する", mob.getPosition().y() < fixture.origin.y() - 7.9);
        }
    }

    @Test
    public void verticalRecoveryWaitsWhileMovementIsBlocked() {
        try (var fixture = new Fixture(null, 0, 3)) {
            fixture.target.setGameMode(GameMode.SPECTATOR);
            var mob = fixture.mob;
            var pit = fixture.origin.add(2, -9, 0);
            fixture.world.setBlock(pit.add(0, -1, 0), Block.STONE);
            mob.teleport(pit).join();
            var blockMovement = dev.astralrecord.dev2.feature.skill.effect.SkillEffects.MOVEMENT_BLOCKED;
            mob.setTag(blockMovement, true);
            long now = System.currentTimeMillis();
            mob.tick(now);
            assertTrue(mob.getPosition().y() < fixture.origin.y() - 8);
            mob.removeTag(blockMovement);
            mob.tick(now + 50);
            assertTrue(mob.getPosition().samePoint(fixture.origin));
        }
    }

    @Test
    public void anEnemyOutsideItsLeashReturnsHomeBeforePickingATargetAgain() {
        try (var fixture = new Fixture(null, 0, 4, 1.6, 5)) {
            var mob = fixture.mob;
            mob.teleport(fixture.origin.add(6, 0, 0)).join();
            long now = System.currentTimeMillis();
            mob.tick(now);
            assertNull("設定範囲の外に出た敵は近い標的を追い続けない", mob.getTarget());
            assertTrue(fixture.origin.samePoint(mob.getNavigator().getGoalPosition()));
            mob.teleport(fixture.origin.add(3, 0, 0)).join();
            mob.tick(now + 50);
            assertNull("範囲内に戻っても出現地点に着くまでは再追跡しない", mob.getTarget());
            mob.teleport(fixture.origin.add(.5, 0, 0)).join();
            mob.tick(now + 100);
            assertNull(mob.getTarget());
            assertNull(mob.getNavigator().getGoalPosition());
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
        final List<Player> players = new ArrayList<>();

        Fixture(Block obstacle, double rise, double targetX) {
            this(obstacle, rise, targetX, 1.6);
        }

        Fixture(Block obstacle, double rise, double targetX, double range) {
            this(obstacle, rise, targetX, range, 16);
        }

        Fixture(Block obstacle, double rise, double targetX, double range, double leash) {
            this(obstacle, rise, targetX, range, leash, ignored -> true);
        }

        Fixture(Block obstacle, double rise, double targetX, double range, double leash, Predicate<Player> eligibility) {
            MinecraftServer.init();
            world = MinecraftServer.getInstanceManager().createInstanceContainer();
            world.loadChunk(origin).join();
            for (int x = 2; x <= 13; x++) {
                for (int z = 5; z <= 11; z++) {
                    world.setBlock(x, 69, z, Block.GRASS_BLOCK);
                    if (x >= 8 && obstacle != null) world.setBlock(x, 70, z, obstacle);
                }
            }
            target = addPlayer("fixture", origin.add(targetX, rise, 0));
            mob = addMob(range, leash, eligibility);
        }

        CombatMob addMob(double range, double leash, Predicate<Player> eligibility) {
            var definition = new MobMaster.Definition("fixture", 1, EntityType.PIG, Component.text("fixture"), 20,
                    CombatDefense.NONE, new MobMaster.Behavior(10, 14, leash, false, 100),
                    new MobMaster.Offense(NormalAttack.Kind.MELEE, 0, 0, 0, 1, range, 0));
            var field = new MobMaster.FieldDefinition(definition, "ENEMY", 0, new JsonObject(),
                    new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
            var spawned = new CombatMob(field, origin, eligibility, ignored -> CombatDefense.NONE);
            spawned.setInstance(world, origin).join();
            spawned.setTarget(target);
            return spawned;
        }

        Player addPlayer(String username, Pos position) {
            var connection = new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {}
                @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            };
            var player = new Player(connection, new GameProfile(UUID.randomUUID(), username));
            connection.setPlayer(player);
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            player.setInstance(world, position).join();
            player.setGameMode(GameMode.ADVENTURE);
            players.add(player);
            return player;
        }

        @Override
        public void close() {
            mob.remove();
            players.forEach(Player::remove);
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
