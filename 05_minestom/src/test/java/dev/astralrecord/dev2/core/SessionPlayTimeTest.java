package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.player.PlayerPlayTimeServiceTest.FakeStore;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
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

public class SessionPlayTimeTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final PlayerSessions sessions = new PlayerSessions();
    private final FakeStore store = new FakeStore();
    private final AtomicLong clock = new AtomicLong();
    private AstralApi api;
    private CharacterState state;
    private PlayerSessions.Session session;

    @Before public void begin() throws Exception {
        MinecraftServer.init();
        var root = temporary.getRoot().toPath();
        var fixture = new StorageTransportFixture();
        api = fixture.connect(root);
        api.startCharacterRuntime();
        state = api.loadCharacter(fixture.playerId(), StorageTransportFixture.masterData().refresh()).state();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        sessions.playTime = store.service(clock::get, root);
        session = sessions.begin(new Player(connection, new GameProfile(fixture.playerId(), "PlayTimeFixture")));
    }

    @After public void shutdown() {
        if (session != null) session.closeLease(api);
        sessions.stopPlayTime();
        sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
        if (api != null) api.stopCharacterRuntime();
    }

    private void advance(long seconds) {
        clock.addAndGet(TimeUnit.SECONDS.toNanos(seconds));
    }

    private void applied() {
        session.character = state;
        session.resumePlayTime(state);
        session.reloading = false;
        session.joining = false;
    }

    @Test public void countsOnlyAfterProjectionIncludingReloadOnAnExistingLease() {
        session.reloading = true;
        assertTrue(session.updateLease(api, state));
        var lease = session.leaseId;
        advance(30);
        applied();
        advance(4);
        session.reloading = true;
        assertTrue(session.updateLease(api, state));
        assertEquals(lease, session.leaseId);
        advance(60);
        applied();
        advance(3);
        session.closeLease(api);
        assertEquals(List.of(7L), store.sentSeconds());
    }

    @Test public void failedProjectionDoesNotCountWhileOldCharacterIsStillDisplayed() {
        session.character = state;
        session.reloading = true;
        assertTrue(session.updateLease(api, state));
        advance(30);
        session.pausePlayTime();
        session.character = null;
        session.reloading = false;
        advance(40);
        session.closeLease(api);
        assertTrue(store.sentSeconds().isEmpty());
    }

    @Test public void reacquiringAuthorityCountsImmediatelyExceptDuringTransfer() {
        session.reloading = true;
        assertTrue(session.updateLease(api, state));
        applied();
        advance(3);
        session.closeLease(api);
        advance(15);
        assertTrue(session.updateLease(api, state));
        advance(5);
        session.closeLease(api);
        session.transferring = true;
        assertTrue(session.updateLease(api, state));
        advance(25);
        session.closeLease(api);
        assertEquals(List.of(3L, 5L), store.sentSeconds());
    }
}
