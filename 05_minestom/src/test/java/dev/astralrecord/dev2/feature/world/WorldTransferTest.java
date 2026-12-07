package dev.astralrecord.dev2.feature.world;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.ChunkRange;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.ChunkLoader;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.world.DimensionType;
import org.junit.BeforeClass;
import org.junit.Test;

public class WorldTransferTest {
    private static final Pos SPAWN = new Pos(1, 64, 1);
    private static final Pos RESPAWN = new Pos(3, 64, 3);

    @BeforeClass public static void registries() {
        MinecraftServer.init();
    }

    @Test public void flatBuilderSpawnUsesGroundBelowLegacyHeightAndPreservesView() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var requested = new Pos(1.5, 64, 1.5, 35, 5);
            var safe = new Pos(1.5, -60, 1.5, 35, 5);
            fixture.destination.loadChunk(0, 0).join();
            fixture.destination.setBlock(1, -61, 1, Block.STONE);
            var result = fixture.transfer.moveToBuilderSpawn(fixture.player, fixture.destination, requested, () -> true);
            fixture.tickContinuation();
            fixture.releaseNeighbor();
            fixture.tickContinuation();
            result.get(2, TimeUnit.SECONDS);
            assertSame(fixture.destination, fixture.player.getInstance());
            assertTrue(safe.samePoint(fixture.player.getPosition()));
            assertEquals(safe, fixture.player.getRespawnPoint());
            assertEquals(35f, fixture.player.getPosition().yaw(), 0f);
        }
    }

    @Test public void builderSpawnWithOnlyLavaRejectsWithoutMovingThePlayer() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            fixture.destination.loadChunk(0, 0).join();
            fixture.destination.setBlock(1, -61, 1, Block.LAVA);
            var result = fixture.transfer.moveToBuilderSpawn(fixture.player, fixture.destination, SPAWN, () -> true);
            fixture.tickContinuation();
            fixture.releaseNeighbor();
            fixture.tickContinuation();
            assertTrue(assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS))
                    .getCause() instanceof IllegalStateException);
            assertSame(fixture.source, fixture.player.getInstance());
            assertEquals(SPAWN, fixture.player.getRespawnPoint());
        }
    }

    @Test public void delayedNeighborSuccessMovesAndUpdatesRespawn() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var result = fixture.move();
            assertFalse(result.isDone());
            fixture.releaseNeighbor();
            fixture.tickContinuation();
            result.get(2, TimeUnit.SECONDS);
            assertSame(fixture.destination, fixture.player.getInstance());
            assertEquals(RESPAWN, fixture.player.getRespawnPoint());
        }
    }

    @Test public void guardedMoveInTheSameWorldUsesTeleportInsteadOfSetInstance() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var target = new Pos(2.5, 65, 2.5, 45, 10);
            var move = fixture.transfer.move(fixture.player, fixture.source, target, RESPAWN, () -> true);
            fixture.tickContinuation();
            move.get(2, TimeUnit.SECONDS);
            assertSame(fixture.source, fixture.player.getInstance());
            assertTrue(target.samePoint(fixture.player.getPosition()));
            assertEquals(RESPAWN, fixture.player.getRespawnPoint());
        }
    }

    @Test public void waystoneRechecksPermissionAndPreservesRespawnPoint() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var target = new Pos(2.5, 65, 2.5, 45, 10);
            var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
            var old = fixture.transfer.move(fixture.player, fixture.source, target, null, allowed::get);
            allowed.set(false);
            fixture.tickContinuation();
            assertThrows(CancellationException.class, old::join);
            assertTrue(SPAWN.samePoint(fixture.player.getPosition()));
            assertEquals(SPAWN, fixture.player.getRespawnPoint());

            allowed.set(true);
            var current = fixture.transfer.move(fixture.player, fixture.source, target, null, allowed::get);
            fixture.tickContinuation();
            current.get(2, TimeUnit.SECONDS);
            assertTrue(target.samePoint(fixture.player.getPosition()));
            assertEquals(SPAWN, fixture.player.getRespawnPoint());
        }
    }

    @Test public void delayedNeighborFailureCompletesInsteadOfHanging() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var result = fixture.move();
            assertFalse(result.isDone());
            var problem = new IllegalStateException("mock neighbor load failure");
            fixture.destination.neighbor.completeExceptionally(problem);
            fixture.tickContinuation();
            assertSame(problem, assertThrows(ExecutionException.class,
                    () -> result.get(2, TimeUnit.SECONDS)).getCause());
            assertSame(fixture.source, fixture.player.getInstance());
            assertEquals(SPAWN, fixture.player.getRespawnPoint());
        }
    }

    @Test public void pendingNeighborTimeoutCannotTeleportAfterItFinallyLoads() throws Exception {
        try (var fixture = new Fixture(250)) {
            var result = fixture.move();
            fixture.tickContinuation();
            assertTrue(assertThrows(ExecutionException.class,
                    () -> result.get(2, TimeUnit.SECONDS)).getCause() instanceof TimeoutException);
            fixture.releaseNeighbor();
            MinecraftServer.getSchedulerManager().process();
            assertSame(fixture.source, fixture.player.getInstance());
            assertEquals(SPAWN, fixture.player.getRespawnPoint());
        }
    }

    @Test public void minestomCancelsAnOlderRawInstanceTransferAfterItsChunksArrive() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var first = fixture.player.setInstance(fixture.destination, SPAWN);
            assertTrue(fixture.destination.neighborRequested);
            assertFalse(first.isDone());

            var alternative = fixture.manager.createInstanceContainer(ChunkLoader.noop());
            try {
                preload(alternative, fixture.player);
                var nextSpawn = new Pos(4, 64, 4);
                fixture.player.setInstance(alternative, nextSpawn).get(2, TimeUnit.SECONDS);
                fixture.releaseNeighbor();
                MinecraftServer.getSchedulerManager().process();

                assertThrows(CancellationException.class, () -> first.get(2, TimeUnit.SECONDS));
                assertSame(alternative, fixture.player.getInstance());
                assertTrue(nextSpawn.samePoint(fixture.player.getPosition()));
                assertTrue(fixture.destination.getPlayers().isEmpty());
            } finally {
                if (fixture.player.getInstance() == alternative) fixture.player.remove();
                fixture.manager.unregisterInstance(alternative);
            }
        }
    }

    @Test public void newerWorldRequestReplacesPendingMove() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var first = fixture.move();
            var alternative = fixture.manager.createInstanceContainer(ChunkLoader.noop());
            try {
                preload(alternative, fixture.player);
                var replacement = fixture.transfer.move(fixture.player, alternative, SPAWN, RESPAWN);
                fixture.tickContinuation();
                replacement.get(2, TimeUnit.SECONDS);
                assertThrows(CancellationException.class, first::join);
                fixture.releaseNeighbor();
                fixture.tickContinuation();
                assertSame(alternative, fixture.player.getInstance());
                assertEquals(RESPAWN, fixture.player.getRespawnPoint());
            } finally {
                if (fixture.player.getInstance() == alternative) fixture.player.remove();
                fixture.manager.unregisterInstance(alternative);
            }
        }
    }

    @Test public void leavingWhileChunksLoadDoesNotCompleteOldMove() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var result = fixture.move();
            fixture.player.getPlayerConnection().disconnect();
            fixture.releaseNeighbor();
            fixture.tickContinuation();
            assertThrows(CancellationException.class, result::join);
            assertSame(fixture.source, fixture.player.getInstance());
            assertEquals(SPAWN, fixture.player.getRespawnPoint());
        }
    }

    @Test public void permissionLostDuringChunkLoadCancelsBeforeChangingWorld() throws Exception {
        try (var fixture = new Fixture(5_000)) {
            var permitted = new java.util.concurrent.atomic.AtomicBoolean(true);
            var result = fixture.transfer.move(fixture.player, fixture.destination, SPAWN, RESPAWN, permitted::get);
            fixture.tickContinuation();
            assertFalse(result.isDone());
            permitted.set(false);
            fixture.releaseNeighbor();
            fixture.tickContinuation();
            assertThrows(CancellationException.class, result::join);
            assertSame(fixture.source, fixture.player.getInstance());
            assertEquals(SPAWN, fixture.player.getRespawnPoint());
        }
    }

    private static void preload(InstanceContainer instance, Player player) throws Exception {
        instance.viewDistance(2);
        int range = Math.min(player.getSettings().viewDistance(), instance.viewDistance()) + 1;
        var waiting = new ArrayList<CompletableFuture<Chunk>>();
        ChunkRange.chunksInRange(SPAWN, range, (x, z) -> waiting.add(instance.loadChunk(x, z)));
        CompletableFuture.allOf(waiting.toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
    }

    private static final class Fixture implements AutoCloseable {
        private final net.minestom.server.instance.InstanceManager manager = MinecraftServer.getInstanceManager();
        private final InstanceContainer source = manager.createInstanceContainer(ChunkLoader.noop());
        private final ControlledInstance destination = new ControlledInstance();
        private final BlockingQueue<Runnable> nextTick = new LinkedBlockingQueue<>();
        private final WorldTransfer transfer;
        private final Player player;

        Fixture(long timeoutMs) throws Exception {
            manager.registerInstance(destination);
            transfer = new WorldTransfer(nextTick::add, TimeUnit.MILLISECONDS.toNanos(timeoutMs));
            var connection = new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) { }
                @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            };
            player = new Player(connection, new GameProfile(UUID.randomUUID(), "TransferProbe"));
            connection.setPlayer(player);
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            preload(source, player);
            preload(destination, player);
            player.setInstance(source, SPAWN).get(2, TimeUnit.SECONDS);
            player.setRespawnPoint(SPAWN);
        }

        CompletableFuture<Void> move() throws InterruptedException {
            var result = transfer.move(player, destination, SPAWN, RESPAWN);
            tickContinuation();
            assertTrue(destination.neighborRequested);
            return result;
        }

        void releaseNeighbor() {
            assertTrue(destination.neighbor.complete(destination.getChunk(1, 0)));
        }

        void tickContinuation() throws InterruptedException {
            Runnable resume = nextTick.poll(2, TimeUnit.SECONDS);
            assertNotNull("no completion queued to the server tick", resume);
            resume.run();
            MinecraftServer.getSchedulerManager().process();
        }

        @Override public void close() {
            if (!player.isRemoved() && player.getInstance() != null) player.remove();
            manager.unregisterInstance(destination);
            manager.unregisterInstance(source);
        }
    }

    private static final class ControlledInstance extends InstanceContainer {
        private final CompletableFuture<Chunk> neighbor = new CompletableFuture<>();
        private boolean neighborRequested;

        private ControlledInstance() {
            super(UUID.randomUUID(), DimensionType.OVERWORLD, ChunkLoader.noop());
        }

        @Override public CompletableFuture<Chunk> loadOptionalChunk(int chunkX, int chunkZ) {
            if (chunkX == 1 && chunkZ == 0) {
                neighborRequested = true;
                return neighbor;
            }
            return loadChunk(chunkX, chunkZ);
        }
    }
}
