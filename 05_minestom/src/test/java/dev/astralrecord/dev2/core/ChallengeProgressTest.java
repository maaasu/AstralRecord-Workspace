package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ChallengeProgressTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private final CompletableFuture<Void> releaseSaves = new CompletableFuture<>();
    private final UUID account = UUID.randomUUID();
    private PlayerSessions sessions;
    private Player player;
    private PlayerSessions.Session session;
    private ChallengeProgress progress;
    private ChallengeJournal journal;

    @Before public void setUp() {
        MinecraftServer.init();
        var root = folder.getRoot().toPath();
        sessions = new PlayerSessions();
        player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), "ChallengeTest"));
        session = sessions.begin(player);
        session.character = new CharacterState(player.getUuid(), account, "fixture", 0, 0, 1, 0,
                "adventurer", "fixture", 1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(),
                List.of(), List.of(), new CharacterHealth(30, Map.of()));
        session.joining = false;

        progress = new ChallengeProgress(root, sessions, null);
        journal = new ChallengeJournal(root);
        // 報酬受領を後ろに並べて、ジャーナルに記録された内容を検査する。
        assertTrue(sessions.submit(session, releaseSaves::join));
    }

    @After public void tearDown() {
        progress.closeJournalWrites();
        sessions.remove(player);
        releaseSaves.complete(null);
        sessions.finish(session, () -> {}).join();
        sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
    }

    @Test public void flushingJournalLeavesItAvailableUntilShutdownFinishes() throws Exception {
        progress.recordDungeonClear(player, UUID.randomUUID(), "first_dungeon");
        assertTrue(progress.flushJournalWrites());
        var first = journal.pending(player.getUuid(), account);
        assertEquals(1, first.size());
        assertEquals("first_dungeon", first.getFirst().subject());

        progress.recordDungeonClear(player, UUID.randomUUID(), "second_dungeon");
        progress.closeJournalWrites();
        assertTrue(progress.flushJournalWrites());
        var both = journal.pending(player.getUuid(), account);
        assertEquals(2, both.size());
        assertEquals(Set.of("first_dungeon", "second_dungeon"), both.stream()
                .map(ChallengeJournal.Event::subject).collect(Collectors.toSet()));
    }

    @Test public void flushingJournalReportsPendingRetryUntilAppendSucceeds() throws Exception {
        var data = Files.createDirectory(folder.getRoot().toPath().resolve("data"));
        var obstacle = Files.createFile(data.resolve("challenge-progress"));
        progress.recordDungeonClear(player, UUID.randomUUID(), "retry_dungeon");
        assertFalse(progress.flushJournalWrites());
        Files.delete(obstacle);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        boolean flushed;
        do {
            MinecraftServer.getSchedulerManager().processTick();
            flushed = progress.flushJournalWrites();
            if (flushed) break;
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);

        assertTrue("再試行後にジャーナルを書き切れませんでした", flushed);
        var pending = journal.pending(player.getUuid(), account);
        assertEquals(1, pending.size());
        assertEquals("retry_dungeon", pending.getFirst().subject());
    }

    @Test(timeout = 15000) public void flushingJournalReportsTimeoutWhileAppendIsBlocked() throws Exception {
        var field = ChallengeProgress.class.getDeclaredField("journal");
        field.setAccessible(true);
        // append() が使うモニターを保持して、書き込みと後続の空タスクを止める。
        synchronized (field.get(progress)) {
            progress.recordDungeonClear(player, UUID.randomUUID(), "blocked_dungeon");
            long started = System.nanoTime();
            assertFalse(progress.flushJournalWrites());
            assertTrue(System.nanoTime() - started >= TimeUnit.SECONDS.toNanos(4));
        }

        assertTrue(progress.flushJournalWrites());
        var pending = journal.pending(player.getUuid(), account);
        assertEquals(1, pending.size());
        assertEquals("blocked_dungeon", pending.getFirst().subject());
    }
}
