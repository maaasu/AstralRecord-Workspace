package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.fishing.service.FishingCatchOutbox;
import dev.astralrecord.dev2.feature.fishing.service.FishingFileJournal;
import dev.astralrecord.dev2.feature.fishing.service.FishingFixtures;
import dev.astralrecord.dev2.feature.fishing.service.FishingReceipt;
import dev.astralrecord.dev2.feature.fishing.service.FishingSettlement;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingRewardLane;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingSnapshotFiles;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStoreFixtures;
import dev.astralrecord.dev2.feature.fishing.service.FishingSession;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

public final class FishingRewardQueueTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final PlayerSessions sessions = new PlayerSessions();
    private final CompletableFuture<Void> release = new CompletableFuture<>();
    private Player player;
    private FishingCatchOutbox archive;
    private PlayerSessions.Session session;

    @Before public void setup() throws IOException {
        archive = new FishingCatchOutbox(temporary.newFolder().toPath());
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "FishReward"));
        connection.setPlayer(player);
        session = sessions.begin(player);
        var account = UUID.randomUUID();
        session.character = new CharacterState(player.getUuid(), account, "fixture", 0, 0, 1, 0,
                "adventurer", "冒険者", 1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(),
                List.of(), List.of(), new CharacterHealth(20, Map.of()));
        session.joining = false;
        session.leaseAccount = account;
        session.leaseId = UUID.randomUUID();
    }

    @After public void cleanup() {
        release.complete(null);
        sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
        sessions.remove(player);
        player.remove();
    }

    @Test public void acceptedCatchWaitsForEightQueuedInventoryTasksInsteadOfBeingDropped() throws Exception {
        var finished = new AtomicInteger();
        for (int i = 0; i < 8; i++) assertTrue(sessions.submit(session, () -> {
            release.join();
            finished.incrementAndGet();
        }));
        assertFalse(sessions.submit(session, () -> fail("ordinary request queue must be full")));
        var catchResult = caught();
        var called = new AtomicInteger();
        var queue = new FishingRewardQueue(sessions, archive, Runnable::run, (owner, current, caught) -> {
            assertSame(player, owner);
            assertSame(session, current);
            assertEquals(catchResult.operation(), caught.operation());
            assertEquals(catchResult.identity(), caught.identity());
            assertEquals(8, finished.get());
            called.incrementAndGet();
        });
        var result = queue.enqueue(player, catchResult);
        assertFalse(result.isDone());
        assertEquals(catchResult.operation(), archive.read(catchResult.operation()).operation());
        release.complete(null);
        assertEquals(FishingRewardQueue.Result.DISPATCHED, result.get(5, TimeUnit.SECONDS));
        assertEquals(1, called.get());
    }

    @Test public void catchIsRecordedOnTheIoWorkerBeforeTheInventoryQueueCanRun() throws Exception {
        assertTrue(sessions.submit(session, release::join));
        var catchResult = caught();
        var ioJobs = new java.util.ArrayDeque<Runnable>();
        var queued = new FishingRewardQueue(sessions, archive, ioJobs::addLast, (owner, current, proof) ->
                assertEquals(catchResult.operation(), proof.operation()));
        var result = queued.enqueue(player, catchResult);
        assertFalse(result.isDone());
        assertNull(archive.read(catchResult.operation())); // ゲーム側では記録を書かない。
        assertEquals(1, ioJobs.size());
        ioJobs.removeFirst().run();
        assertNotNull(archive.read(catchResult.operation()));
        assertFalse(result.isDone()); // 所持品キューはまだ待機中。
        release.complete(null);
        assertEquals(FishingRewardQueue.Result.DISPATCHED, result.get(5, TimeUnit.SECONDS));
    }

    @Test public void changingLeaseWhileWaitingCannotWriteToTheNextCharacter() throws Exception {
        assertTrue(sessions.submit(session, release::join));
        var catchResult = caught();
        var queue = new FishingRewardQueue(sessions, archive, Runnable::run, (owner, current, caught) -> fail("stale catch dispatched"));
        var result = queue.enqueue(player, catchResult);
        assertFalse(result.isDone());
        session.leaseId = UUID.randomUUID();
        release.complete(null);
        assertEquals(FishingRewardQueue.Result.STALE, result.get(5, TimeUnit.SECONDS));
        assertEquals(catchResult.identity().lease(), archive.read(catchResult.operation()).identity().lease());
        assertEquals(FishingRewardQueue.Result.STALE, queue.enqueue(player, catchResult).get(5, TimeUnit.SECONDS));
    }

    @Test public void uncertainDispatchIsReturnedWithoutAnotherSubmit() throws Exception {
        var called = new AtomicInteger();
        var queue = new FishingRewardQueue(sessions, archive, Runnable::run, (owner, current, caught) -> {
            called.incrementAndGet();
            throw new IOException("fixture acknowledgement lost");
        });
        var failure = assertThrows(ExecutionException.class, () -> queue.enqueue(player, caught()).get(5, TimeUnit.SECONDS));
        assertTrue(failure.getCause() instanceof IOException);
        assertEquals(1, called.get());
    }

    @Test public void queuedCatchUsesTheFrozenBagPlanAndOnlyReadsTheReceiptAfterUncertainSave() throws Exception {
        var catchResult = caught();
        var item = catchResult.fish().caughtItemId();
        var intent = new FishingSettlement.Intent(catchResult.operation(), session.character.accountId(),
                session.leaseId, item, catchResult.fish().caughtAmount());
        var bag = InventoryStoreFixtures.mainHandMenus(player.getUuid(), session.character.accountId(), false);
        var directory = temporary.newFolder().toPath();
        var plans = new FishingSnapshotFiles(java.nio.file.Files.createDirectory(directory.resolve("plans")));
        var journal = new FishingFileJournal(java.nio.file.Files.createDirectory(directory.resolve("journal")));
        var posts = new AtomicInteger();
        var reads = new AtomicInteger();
        var transport = new FishingSettlement.Transport() {
            @Override public FishingSettlement.Reply submit(FishingSettlement.Intent sent) throws IOException {
                assertEquals(intent, sent);
                assertNotNull(plans.read(sent.operation()));
                posts.incrementAndGet();
                throw new IOException("fixture connection closed after submit");
            }
            @Override public FishingReceipt find(FishingSettlement.Intent sent) {
                reads.incrementAndGet();
                return new FishingReceipt(sent.operation(), Map.of(item, 1L), Map.of(), 34, true);
            }
        };
        var lane = new FishingRewardLane(plans, new FishingSettlement(journal, transport));
        var outcome = new java.util.concurrent.atomic.AtomicReference<FishingSettlement.Entry>();
        var queue = new FishingRewardQueue(sessions, archive, Runnable::run, (owner, current, caught) ->
                outcome.set(lane.acceptFrozen(bag, intent, () -> caught, current.leaseId)));

        assertThrows(ExecutionException.class, () -> queue.enqueue(player, catchResult).get(5, TimeUnit.SECONDS));
        assertEquals(1, posts.get());
        assertEquals(0, reads.get());
        assertEquals(FishingRewardQueue.Result.DISPATCHED, queue.enqueue(player, catchResult).get(5, TimeUnit.SECONDS));
        assertEquals(FishingSettlement.State.SAVED, outcome.get().state());
        assertEquals(1, posts.get());
        assertEquals(1, reads.get());
        assertEquals(1, bag.container("BAG").rows().size()); // 元の表示に未確定品を追加しない。
    }

    @Test public void externalInventoryKeepsTheSameFishReceiptAndNeverRetriesTheMutation() throws Exception {
        var caught = caught();
        var account = caught.identity().character();
        var bag = InventoryStoreFixtures.mainHandMenus(player.getUuid(), account, false);
        var root = temporary.newFolder().toPath();
        var files = new FishingSnapshotFiles(java.nio.file.Files.createDirectory(root.resolve("plans")));
        var journal = new FishingFileJournal(java.nio.file.Files.createDirectory(root.resolve("journal")));
        var posts = new AtomicInteger();
        var lookups = new AtomicInteger();
        var lane = new FishingRewardLane(files, new FishingSettlement(journal, new FishingSettlement.Transport() {
            @Override public FishingSettlement.Reply submit(FishingSettlement.Intent intent) throws IOException {
                posts.incrementAndGet();
                throw new IOException("reply lost");
            }
            @Override public FishingReceipt find(FishingSettlement.Intent intent) {
                if (lookups.incrementAndGet() == 1) return null;
                return new FishingReceipt(intent.operation(), Map.of(intent.item(), 1L), Map.of(), 34, true);
            }
        }));
        var request = new FishingExternalRequest(lane, bag, caught, () -> session.leaseId);
        assertThrows(IOException.class, request::submit);
        var operation = new ExternalInventoryActions.Pending(player, account, false, unused -> request);
        operation.request = request;
        operation.uncertain = true;
        session.externalInventory = operation;
        var external = new ExternalInventoryActions(null, sessions, null);

        assertThrows(IOException.class, () -> external.reconcile(session));
        assertTrue(session.uncertainInventory);
        assertSame(operation, session.externalInventory);
        assertFalse(operation.result.isDone());

        external.reconcile(session);
        var result = operation.result.join();
        assertEquals("COMPLETED", result.get("status").getAsString());
        assertEquals(caught.operation().toString(), result.get("operationId").getAsString());
        assertEquals(1L, result.getAsJsonObject("fishingReceipt").getAsJsonObject("accepted")
                .get(caught.fish().caughtItemId()).getAsLong());
        assertEquals(1, posts.get());
        assertEquals(2, lookups.get());
        assertNull(session.externalInventory);
        assertFalse(session.uncertainInventory);

        session.leaseId = UUID.randomUUID();
        assertEquals("STALE", request.submit().get("status").getAsString());
        assertEquals(1, posts.get());
    }

    private FishingSession.Catch caught() {
        var identity = new FishingSession.Identity(player.getUuid(), session.character.accountId(),
                session.connectionIdentity(), session.leaseId, UUID.randomUUID());
        return new FishingSession.Catch(UUID.randomUUID(), identity, FishingFixtures.catalog().find("fixture_world", 1),
                FishingFixtures.FISH);
    }
}
