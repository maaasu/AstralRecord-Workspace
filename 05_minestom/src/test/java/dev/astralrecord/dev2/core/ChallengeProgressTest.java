package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ChallengeProgressTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void flushingJournalLeavesItAvailableUntilShutdownFinishes() throws Exception {
        MinecraftServer.init();
        var root = folder.getRoot().toPath();
        var sessions = new PlayerSessions();
        var player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), "ChallengeTest"));
        UUID account = UUID.randomUUID();
        var session = sessions.begin(player);
        session.character = new CharacterState(player.getUuid(), account, "fixture", 0, 0, 1, 0,
                "adventurer", "fixture", 1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(),
                List.of(), List.of(), new CharacterHealth(30, Map.of()));
        session.joining = false;

        var progress = new ChallengeProgress(root, sessions, null);
        var journal = new ChallengeJournal(root);
        var releaseSaves = new CompletableFuture<Void>();
        try {
            // 報酬受領を後ろに並べて、ジャーナルに記録された内容を検査する。
            assertTrue(sessions.submit(session, releaseSaves::join));
            progress.recordDungeonClear(player, UUID.randomUUID(), "first_dungeon");
            progress.flushJournalWrites();
            var first = journal.pending(player.getUuid(), account);
            assertEquals(1, first.size());
            assertEquals("first_dungeon", first.getFirst().subject());

            progress.recordDungeonClear(player, UUID.randomUUID(), "second_dungeon");
            progress.closeJournalWrites();
            progress.flushJournalWrites();
            var both = journal.pending(player.getUuid(), account);
            assertEquals(2, both.size());
            assertEquals(Set.of("first_dungeon", "second_dungeon"), both.stream()
                    .map(ChallengeJournal.Event::subject).collect(Collectors.toSet()));
        } finally {
            progress.closeJournalWrites();
            sessions.remove(player);
            releaseSaves.complete(null);
            sessions.finish(session, () -> {}).join();
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
        }
    }
}
