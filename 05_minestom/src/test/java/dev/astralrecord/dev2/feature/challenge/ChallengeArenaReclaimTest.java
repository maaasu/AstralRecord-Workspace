package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerProcess;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.instance.InstanceUnregisterEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.UncheckedIOException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public class ChallengeArenaReclaimTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void closingRetainsCapacityUntilPrivateCopyDeletionSucceeds() throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            Path copy = temp.newFolder("private-copy").toPath();
            Path one = Files.writeString(copy.resolve("level.dat"), "temporary");
            Path region = Files.createDirectory(copy.resolve("region"));
            Path two = Files.writeString(region.resolve("r.0.0.mca"), "temporary");
            var arena = new ChallengeArena(process.instance().createInstanceContainer(), copy, null);
            var preparing = new CompletableFuture<ChallengeArena>();
            var firstCleanup = new CompletableFuture<Void>();
            var secondCleanup = new CompletableFuture<Void>();
            var calls = new AtomicInteger();
            var unregistrations = new AtomicInteger();
            var closed = new AtomicInteger();
            Thread owner = Thread.currentThread();
            MinecraftServer.getGlobalEventHandler().addListener(InstanceUnregisterEvent.class, event -> {
                if (event.getInstance() == arena.instance()) {
                    assertSame(owner, Thread.currentThread());
                    unregistrations.incrementAndGet();
                }
            });
            var runs = new ChallengeRuns(copy.getParent(), null, new ChallengeRuns.Hooks() {
                @Override public boolean isCurrent(Player player) { return true; }
                @Override public CompletableFuture<? extends Entity> spawn(
                        Instance instance, String mobId, int level, Pos position) {
                    throw new AssertionError("開始前に停止した挑戦で敵を出現させない");
                }
                @Override public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome,
                                               List<Player> eligible) {}
                @Override public void closed(ChallengeRuns.Run run) {
                    assertSame(owner, Thread.currentThread());
                    assertFalse(Files.exists(copy));
                    closed.incrementAndGet();
                }
            }, new ChallengeRuns.Limits(OptionalInt.of(1), OptionalInt.empty()), ignored -> preparing,
                    candidate -> {
                        assertSame(arena, candidate);
                        assertFalse(process.instance().getInstances().contains(arena.instance()));
                        return switch (calls.incrementAndGet()) {
                            case 1 -> throw new RejectedExecutionException("fixture: queue full");
                            case 2 -> firstCleanup;
                            case 3 -> {
                                assertFalse(Files.exists(one));
                                assertTrue(Files.exists(two));
                                yield secondCleanup;
                            }
                            default -> throw new AssertionError("削除タスクの重複");
                        };
                    });
            var leader = player("Leader");
            var waiting = player("Waiting");
            var definition = new ChallengeCatalog.Definition(ChallengeType.BOSS, "test", "試験",
                    new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 5),
                    "fixed_test", Pos.ZERO, Pos.ZERO, 1, 4, 900, 0, 5, 1, new JsonObject());
            var ready = runs.start(definition, UUID.randomUUID(), List.of(leader), leader);
            var run = runs.find(leader).orElseThrow();
            runs.stop(run);
            assertTrue(ready.isCompletedExceptionally());
            preparing.complete(arena);
            await(process, () -> calls.get() >= 1);
            if (calls.get() == 1) runs.tick(run);
            assertEquals(2, calls.get());
            runs.tick(run);
            assertEquals(2, calls.get());
            assertEquals(1, unregistrations.get());
            assertEquals(ChallengeRuns.State.CLOSING, run.state());
            assertSame(run, runs.active().iterator().next());
            assertTrue(runs.find(leader).isPresent());
            var capacity = assertThrows(CompletionException.class,
                    () -> runs.start(definition, UUID.randomUUID(), List.of(waiting), waiting).join());
            assertTrue(capacity.getCause() instanceof ChallengeRuns.CapacityReached);
            var stopped = runs.shutdown();
            assertFalse(stopped.isDone());
            assertFalse(runs.reopen());
            Files.delete(one);
            firstCleanup.completeExceptionally(new UncheckedIOException(new IOException("fixture: partial deletion")));
            runs.tick(run);
            assertEquals(2, calls.get());
            runs.tick(run);
            assertEquals(3, calls.get());
            assertFalse(stopped.isDone());
            assertEquals(0, closed.get());
            // 本物のファイル処理を呼び出し、所有者が完了を受け取るまでは CLOSED にしない。
            arena.removeCopyAsync().get(10, TimeUnit.SECONDS);
            secondCleanup.complete(null);
            assertEquals(ChallengeRuns.State.CLOSING, run.state());
            runs.tick(run);
            runs.tick(run);
            assertEquals(ChallengeRuns.State.CLOSED, run.state());
            assertEquals(1, closed.get());
            assertEquals(1, unregistrations.get());
            assertTrue(runs.active().isEmpty());
            assertTrue(runs.find(leader).isEmpty());
            assertTrue(stopped.isDone());
            assertTrue(runs.reopen());
            arena.removeCopyAsync().get(10, TimeUnit.SECONDS);
        } finally {
            process.stop();
        }
    }

    private static Player player(String name) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), name));
    }

    private static void await(ServerProcess process, BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!done.getAsBoolean() && System.nanoTime() < deadline) {
            process.ticker().tick(System.nanoTime());
            Thread.sleep(2);
        }
        assertTrue(done.getAsBoolean());
    }
}
