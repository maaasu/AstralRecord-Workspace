package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;

import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerProcess;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.*;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

import org.junit.Test;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

public class ChallengeRunsTest {
    @Test
    public void reservationsRoomsRewardsAndClosingAreIsolated() throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var first = player("First");
            var second = player("Second");
            var ally = player("Ally");
            var viewer = player("Viewer");
            first.setInstance(lobby, new Pos(1, 64, 1)).join();
            second.setInstance(lobby, new Pos(3, 64, 3)).join();
            ally.setInstance(lobby, new Pos(5, 64, 5)).join();
            viewer.setInstance(lobby, new Pos(7, 64, 7)).join();
            var mobs = new HashMap<Instance, Entity>();
            var outcomes = new HashMap<UUID, List<ChallengeRuns.Outcome>>();
            var runs =
                    new ChallengeRuns(
                            Path.of("."),
                            null,
                            new ChallengeRuns.Hooks() {
                                public boolean isCurrent(Player p) {
                                    return true;
                                }

                                public CompletableFuture<? extends Entity> spawn(
                                        Instance instance, String id, int level, Pos pos) {
                                    Entity mob = new Entity(EntityType.ZOMBIE);
                                    mobs.put(instance, mob);
                                    return mob.setInstance(instance, pos).thenApply(v -> mob);
                                }

                                public void resolved(
                                        ChallengeRuns.Run run,
                                        ChallengeRuns.Outcome outcome,
                                        List<Player> players) {
                                    outcomes.computeIfAbsent(run.id(), k -> new ArrayList<>())
                                            .add(outcome);
                                }
                            });
            var def = definition();
            var fa = runs.start(def, UUID.randomUUID(), List.of(first, ally), first);
            assertTrue(
                    runs.start(def, UUID.randomUUID(), List.of(first), first)
                            .isCompletedExceptionally());
            var fb = runs.start(def, UUID.randomUUID(), List.of(second), second);
            await(process, () -> fa.isDone() && fb.isDone());
            var a = fa.join();
            var b = fb.join();
            assertNotSame(a.instance(), b.instance());
            a.instance().setBlock(0, 65, 0, Block.GOLD_BLOCK);
            assertNotEquals(Block.GOLD_BLOCK, b.instance().getBlock(0, 65, 0));
            for (int tick = 0; tick < 10; tick++) {
                runs.tick(a);
                runs.tick(b);
            }
            assertTrue(mobs.isEmpty());
            assertEquals(1, a.stage());
            var rooms =
                    new DungeonRooms(
                            def.raw(),
                            a.id().getMostSignificantBits() ^ a.id().getLeastSignificantBits());
            assertTrue(runs.spectate(viewer, a));
            await(process, () -> viewer.getInstance() == a.instance());
            runs.moved(viewer, rooms.center(1));
            assertTrue(mobs.isEmpty());
            assertFalse(runs.joinEmergency(ally, a, 1));
            var emergency = runs.emergency(first, a, 1);
            await(process, emergency::isDone);
            assertTrue(emergency.join());
            assertTrue(runs.joinEmergency(ally, a, 1));
            assertFalse(runs.joinEmergency(ally, a, 1));
            assertTrue(runs.dungeonMap(first, a).cooldown() > 0);
            var bRooms =
                    new DungeonRooms(
                            def.raw(),
                            b.id().getMostSignificantBits() ^ b.id().getLeastSignificantBits());
            runs.moved(second, bRooms.center(1));
            await(process, () -> mobs.size() == 2);
            Entity firstMob = mobs.get(a.instance());
            assertTrue(runs.defeated(firstMob, first));
            assertFalse(runs.defeated(firstMob, first));
            await(process, () -> a.stage() == 2);
            assertEquals(1, b.stage());
            assertFalse(runs.emergency(first, a, 2).join());
            runs.moved(first, rooms.center(2));
            await(process, () -> mobs.get(a.instance()) != firstMob);
            Entity boss = mobs.get(a.instance());
            assertTrue(runs.defeated(boss, first));
            assertFalse(runs.defeated(boss, first));
            await(process, () -> a.state() == ChallengeRuns.State.RESULT);
            assertEquals(Block.CHEST, a.instance().getBlock(a.rewardPosition()));
            runs.stop(a);
            runs.stop(a);
            await(process, () -> a.state() == ChallengeRuns.State.CLOSED);
            assertSame(lobby, first.getInstance());
            assertSame(lobby, viewer.getInstance());
            assertEquals(List.of(ChallengeRuns.Outcome.VICTORY), outcomes.get(a.id()));
            assertEquals(ChallengeRuns.State.RUNNING, b.state());
            assertTrue(runs.death(second));
            await(process, () -> b.state() == ChallengeRuns.State.CLOSED);
            assertEquals(List.of(ChallengeRuns.Outcome.DEFEAT), outcomes.get(b.id()));
            assertTrue(runs.active().isEmpty());
            var interrupted = runs.start(def, UUID.randomUUID(), List.of(first), first);
            var shutdown = runs.shutdown();
            await(process, shutdown::isDone);
            assertTrue(interrupted.isCompletedExceptionally());
            assertTrue(runs.active().isEmpty());
            first.remove();
            second.remove();
            ally.remove();
            viewer.remove();
            process.instance().unregisterInstance(lobby);
        } finally {
            process.stop();
        }
    }

    private static ChallengeCatalog.Definition definition() {
        var raw =
                JsonParser.parseString(
                                """
                                {"generation":{"roomCount":{"min":3,"max":3}},"encounter":{"mobsPerRoom":{"min":1,"max":1},
                                "normalMobPool":[{"mobId":"mob:test","level":1,"weight":1}],"bossMobId":"mob:boss","bossMobLevel":2}}
                                """)
                        .getAsJsonObject();
        return new ChallengeCatalog.Definition(
                ChallengeType.DUNGEON,
                "test",
                "試験",
                new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 5),
                null,
                null,
                null,
                1,
                4,
                900,
                0,
                5,
                1,
                raw);
    }

    private static Player player(String name) {
        var connection =
                new PlayerConnection() {
                    @Override
                    public void sendPacket(SendablePacket packet) {}

                    @Override
                    public SocketAddress getRemoteAddress() {
                        return new InetSocketAddress("127.0.0.1", 0);
                    }
                };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        Player p = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        p.setHasPhysics(false);
        p.setNoGravity(true);
        return p;
    }

    private static void await(ServerProcess process, BooleanSupplier done) throws Exception {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (!done.getAsBoolean() && System.nanoTime() < deadline) {
            process.ticker().tick(System.nanoTime());
            Thread.sleep(2);
        }
        assertTrue("処理が期限までに完了しませんでした", done.getAsBoolean());
    }
}
