package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class QuestFailureNoticeTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void oldDictionaryStillExplainsAQuestApiFailureWithoutThrowingOnTheTick() throws Exception {
        var messages = checkQuestReadFailure(true, false);
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst(), messages.getFirst().contains("もう一度"));
    }

    @Test public void errorForAnOldCharacterGenerationIsNotShownAfterSwitching() throws Exception {
        assertTrue(checkQuestReadFailure(false, true).isEmpty());
    }

    @Test public void questWorkQueuedBeforeSameCharacterReloadIsNotRun() throws Exception {
        verifyGeneration(true);
    }

    @Test public void successfulQuestReplyFromBeforeReloadDoesNotRender() throws Exception {
        verifyGeneration(false);
    }

    private void verifyGeneration(boolean beforeWork) throws Exception {
        MinecraftServer.init();
        var root = directory.getRoot().toPath();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(root);
        Files.copy(Path.of("config/lang/quest-ja.json"), root.resolve("config/lang/quest-ja.json"));
        var masters = StorageTransportFixture.masterData();
        var snapshot = masters.refresh();
        var sessions = new PlayerSessions();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(fixture.playerId(), "QuestGeneration"));
        var release = new CountDownLatch(1);
        var reads = new AtomicInteger();
        var displays = new AtomicInteger();
        dev.astralrecord.dev2.feature.quest.gui.QuestMenus.Work work = (owner, account, lease, limit, lang) -> {
            reads.incrementAndGet();
            return displays::incrementAndGet;
        };
        try {
            var session = sessions.begin(player);
            session.character = api.loadCharacter(player.getUuid(), snapshot).state();
            session.joining = false;
            var actions = new QuestActions(root, api, masters, sessions);
            if (beforeWork) {
                assertTrue(sessions.submit(session, () -> {
                    try { release.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                }));
            }
            actions.submitQuest(player, work);
            if (!beforeWork) sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            session.characterGeneration++;
            release.countDown();
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();

            assertEquals(beforeWork ? 0 : 1, reads.get());
            assertEquals(0, displays.get());
            actions.submitQuest(player, work);
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
            assertEquals(beforeWork ? 1 : 2, reads.get());
            assertEquals(1, displays.get());
        } finally {
            release.countDown();
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
        }
    }

    private java.util.List<String> checkQuestReadFailure(boolean oldDictionary, boolean switchCharacter) throws Exception {
        MinecraftServer.init();
        var exceptions = new ArrayList<Throwable>();
        var exceptionManager = MinecraftServer.getExceptionManager();
        exceptionManager.setExceptionHandler(exceptions::add);
        var root = directory.getRoot().toPath();
        var fixture = new StorageTransportFixture();
        var catalog = JsonParser.parseString(Files.readString(Path.of("config/lang/ja.json"))).getAsJsonObject();
        if (oldDictionary) catalog.remove("quest_unavailable");
        var api = fixture.connect(root, catalog.toString());
        fixture.failQuestReads();
        Files.copy(Path.of("config/lang/quest-ja.json"), root.resolve("config/lang/quest-ja.json"));
        var masters = StorageTransportFixture.masterData();
        var snapshot = masters.refresh();
        var sessions = new PlayerSessions();
        var notices = new ArrayList<String>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(fixture.playerId(), "QuestError")) {
            @Override public void sendMessage(Component message) {
                notices.add(PlainTextComponentSerializer.plainText().serialize(message));
            }
        };
        try {
            var session = sessions.begin(player);
            session.character = api.loadCharacter(player.getUuid(), snapshot).state();
            session.joining = false;
            var actions = new QuestActions(root, api, masters, sessions);
            actions.refreshTracking(player);
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            if (switchCharacter) session.characterGeneration++;
            MinecraftServer.getSchedulerManager().processTick();
            assertTrue(exceptions.toString(), exceptions.isEmpty());
            return notices;
        } finally {
            exceptionManager.setExceptionHandler(null);
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
        }
    }
}
