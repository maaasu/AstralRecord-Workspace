package dev.astralrecord.dev2.core;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class ClassSelectionActionsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void javaOpensAndChangesOnce() throws Exception { check("ClassFixture"); }
    @Test public void bedrockOpensTheSameLogicalPageAndPreservesHistory() throws Exception { check(".Bedrock"); }

    private void check(String name) throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var sessions = new PlayerSessions();
        var root = temporary.getRoot().toPath();
        var api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        var masters = StorageTransportFixture.masterDataWithItemsAndClasses(List.of(), List.of(JsonParser.parseString("""
                {"schemaVersion":1,"id":"hunter","name":"&aハンター","classGui":{"slot":13},
                 "type":"CLASS","unlockLevel":15,"icon":"BOW","baseStats":[],"growthPerLevel":[]}
                """).getAsJsonObject()));
        var catalogue = masters.refresh();
        var inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(fixture.playerId(), name));
        wire.setPlayer(player);
        player.setInstance(world, new Pos(8,64,8)).get(5, TimeUnit.SECONDS);
        var session = sessions.begin(player);
        api.startCharacterRuntime();
        try {
            fixture.startClassSelectionFixture();
            session.character = api.loadCharacter(player.getUuid(), catalogue).state();
            session.joining = false;
            session.leaseAccount = session.character.accountId();
            session.leaseId = fixture.join(api);
            session.inventoryDefinitions = catalogue;
            var reloads = new AtomicInteger();
            var menus = new ClassSelectionActions(sessions, api, inventory, p -> reloads.incrementAndGet(), p -> false);
            menus.open(player, () -> false);
            flush(sessions, session);
            assertNull(player.getOpenInventory());
            menus.open(player, () -> true);
            flush(sessions, session);
            var display = player.getOpenInventory();
            var logical = (ActionMenu) BedrockInventoryBridge.page(display);
            assertNotNull(logical);
            assertFalse(logical.getItemStack(13).isAir());
            ActionMenu.click(new InventoryPreClickEvent(display, player, new Click.Left(13)));
            ActionMenu.click(new InventoryPreClickEvent(display, player, new Click.Left(13)));
            flush(sessions, session);
            assertEquals(1, reloads.get());
            assertNull(player.getOpenInventory());
            assertFalse(session.economyBusy);
            var account = api.inventoryAccount(player.getUuid(), fixture.accountId());
            assertEquals("hunter", account.get("classId").getAsString());
            assertEquals(7, account.get("classLevel").getAsInt());
            assertEquals(555, account.get("classExperience").getAsLong());
            assertEquals(2, account.getAsJsonArray("classProgresses").size());
            assertEquals(4, account.get("progressVersion").getAsInt());
        } finally {
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static void flush(PlayerSessions sessions, PlayerSessions.Session session) throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }
}
