package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientStatusPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FieldDeathCountdownTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void blocksNativeRespawnUntilTenSecondsAndNeverResumesAnotherCharacterOrArena() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(directory.getRoot().toPath());
        var sessions = new PlayerSessions();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var dead = new AtomicBoolean(false);
        var arena = new AtomicBoolean(false);
        var clock = new AtomicLong();
        var healed = new AtomicInteger();
        var titles = new ArrayList<Title>();
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(fixture.playerId(), "DeathFixture")) {
            @Override public boolean isDead() { return dead.get(); }
            @Override public void showTitle(Title title) { titles.add(title); }
        };
        wire.setPlayer(player);
        player.setInstance(world, new Pos(8.5, 64, 8.5)).join();
        var session = sessions.begin(player);
        try {
            api.startCharacterRuntime();
            session.character = api.loadCharacter(player.getUuid(), StorageTransportFixture.masterData().refresh()).state();
            session.joining = false;
            var countdown = new FieldDeathCountdown(sessions, new FieldDeathCountdown.Recovery() {
                @Override public boolean managed(Instance local) { return local == world; }
                @Override public void respawn(Player owner, Instance local, BooleanSupplier current) {
                    assertSame(player, owner);
                    assertSame(world, local);
                    assertTrue(current.getAsBoolean());
                    dead.set(false);
                    healed.incrementAndGet();
                }
            }, ignored -> arena.get(), MessageCatalog.load(Path.of("."), ""), clock::get);
            var nativeDeath = Component.text("native");
            var death = new PlayerDeathEvent(player, nativeDeath, nativeDeath);
            countdown.died(death);
            assertNull(death.getDeathText());
            assertNull(death.getChatMessage());
            dead.set(true);
            var early = respawnPacket(player);
            countdown.input(early);
            assertTrue(early.isCancelled());
            clock.set(9_001_000_000L);
            countdown.tick(player);
            assertEquals(0, healed.get());
            assertTrue(PlainTextComponentSerializer.plainText().serialize(titles.getLast().subtitle()).contains("1 秒"));
            clock.set(10_000_000_000L);
            countdown.tick(player);
            countdown.tick(player);
            assertEquals(1, healed.get());
            assertEquals(List.of("死亡しました", "死亡しました"), titles.stream()
                    .map(t -> PlainTextComponentSerializer.plainText().serialize(t.title())).toList());

            arena.set(true);
            countdown.died(death = new PlayerDeathEvent(player, nativeDeath, nativeDeath));
            assertSame(nativeDeath, death.getDeathText());
            arena.set(false);
            countdown.died(new PlayerDeathEvent(player, nativeDeath, nativeDeath));
            dead.set(true);
            session.characterGeneration++;
            clock.addAndGet(10_000_000_000L);
            countdown.tick(player);
            var afterSwitch = respawnPacket(player);
            countdown.input(afterSwitch);
            assertFalse(afterSwitch.isCancelled());
            assertEquals(1, healed.get());
        } finally {
            sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static PlayerPacketEvent respawnPacket(Player player) {
        return new PlayerPacketEvent(player, new ClientStatusPacket(ClientStatusPacket.Action.PERFORM_RESPAWN));
    }
}
