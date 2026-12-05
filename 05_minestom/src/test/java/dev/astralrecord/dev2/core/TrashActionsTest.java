package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryCloseEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TrashActionsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final PlayerSessions sessions = new PlayerSessions();
    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private AstralApi api;
    private Player player;
    private InventoryActions inventory;
    private TrashActions trash;
    private PlayerSessions.Session session;
    private UUID ore;
    private UUID blade;

    @After
    public void close() {
        if (player != null) player.remove();
        sessions.shutdown(connection -> {
            var active = sessions.remove(connection);
            if (active != null) active.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
    }

    @Test
    public void trashPreviewAndCancelDoNotChangeOwnershipButConfirmSavesOnce() throws Exception {
        open("TrashFixture");
        int reads = fixture.inventoryReadCount();
        var original = session.inventory.view();
        clickBottom(new Click.Right(9));
        assertEquals(2, player.getInventory().getItemStack(9).amount());
        assertEquals(3, player.getOpenInventory().getItemStack(0).amount());
        assertSame(original, session.inventory.view());
        assertEquals(5, session.inventory.view().row(ore).quantity());
        assertEquals(0, fixture.postCount());

        clickTop(new Click.Left(0));
        assertEquals(3, player.getInventory().getItemStack(9).amount());
        assertEquals(2, player.getOpenInventory().getItemStack(0).amount());
        clickTop(new Click.Left(53));
        assertEquals(27, player.getOpenInventory().getSize());
        clickTop(new Click.Left(14));
        assertEquals(54, player.getOpenInventory().getSize());
        assertEquals(5, player.getInventory().getItemStack(9).amount());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, player.getOpenInventory().getItemStack(0).material());
        assertEquals(0, fixture.postCount());
        assertSame(original, session.inventory.view());

        clickBottom(new Click.RightShift(9));
        clickTop(new Click.Left(53));
        clickTop(new Click.Left(12));
        assertNull(player.getOpenInventory());
        assertNull(session.inventory.view().row(ore));
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.commitCount());
        assertEquals(reads, fixture.inventoryReadCount());
    }

    @Test
    public void bedrockLogicalMenuReplacementReturnsTheUnconfirmedHotbarItem() throws Exception {
        replacementReturnsDraft(".TrashFixture", true);
    }

    @Test
    public void javaSeparateMenuReplacementReturnsTheUnconfirmedHotbarItem() throws Exception {
        replacementReturnsDraft("TrashFixture", false);
    }

    private void replacementReturnsDraft(String username, boolean bedrock) throws Exception {
        open(username);
        var window = player.getOpenInventory();
        var original = session.inventory.view();
        Material originalIcon = player.getInventory().getItemStack(2).material();
        assertNotEquals(Material.AIR, originalIcon);
        clickBottom(new Click.Left(2));
        assertNotEquals(originalIcon, player.getInventory().getItemStack(2).material());
        assertEquals(originalIcon, player.getOpenInventory().getItemStack(0).material());
        assertSame(original, session.inventory.view());
        assertNotNull(session.inventory.view().row(blade));

        var replacement = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("別メニュー"));
        assertSame(bedrock ? window : replacement, BedrockInventoryBridge.open(player, replacement));
        assertSame(replacement, BedrockInventoryBridge.page(player.getOpenInventory()));
        assertFalse(trash.isOpen(player));
        assertEquals(originalIcon, player.getInventory().getItemStack(2).material());
        assertSame(original, session.inventory.view());
        assertEquals(0, fixture.postCount());
    }

    @Test
    public void closingTheJavaConfirmationReturnsEverything() throws Exception {
        open("TrashFixture");
        clickBottom(new Click.LeftShift(9));
        clickTop(new Click.Left(53));
        player.closeInventory(true, player.getOpenInventory().getWindowId());
        assertNull(player.getOpenInventory());
        assertEquals(5, player.getInventory().getItemStack(9).amount());
        assertEquals(5, session.inventory.view().row(ore).quantity());
        assertFalse(session.inventory.dirty());
        assertEquals(0, fixture.postCount());
    }

    @Test
    public void protectedEquipmentCannotEnterTheTrashDraft() throws Exception {
        open("TrashFixture", true);
        var original = session.inventory.view();
        var shown = player.getInventory().getItemStack(2);
        clickBottom(new Click.Left(2));
        assertEquals(shown, player.getInventory().getItemStack(2));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, player.getOpenInventory().getItemStack(0).material());
        assertSame(original, session.inventory.view());
        assertEquals(0, fixture.postCount());
    }

    @Test
    public void departureRecoversConfirmedDisposalAndKeepsTheUnconfirmedDraft() throws Exception {
        open("TrashFixture");
        fixture.loseNextAcknowledgementAndLookup();
        clickBottom(new Click.Right(9));
        clickTop(new Click.Left(53));
        clickTop(new Click.Left(12));
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        assertTrue(session.inventory.dirty());
        assertEquals(1, fixture.commitCount());
        assertEquals(1, fixture.probeCount());

        trash.open(player);
        clickBottom(new Click.RightShift(9));
        assertEquals(2, player.getOpenInventory().getItemStack(0).amount());
        assertEquals(2, session.inventory.view().row(ore).quantity());

        Path root = temporary.getRoot().toPath();
        Files.copy(Path.of("config/lang/login-ja.json"), root.resolve("config/lang/login-ja.json"));
        var transfers = new LobbyTransfers(api, sessions, new LoginPresentation(root), inventory, root);
        UUID retiredLease = session.leaseId;
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        assertFalse(session.inventory.dirty());
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.commitCount());
        String snapshot = fixture.postedSnapshotIds().getFirst();
        assertEquals(List.of(snapshot, snapshot), fixture.probedSnapshotIds());

        UUID newLease = fixture.join(api);
        try {
            assertNotEquals(retiredLease, newLease);
            var loaded = inventory.store.load(fixture.playerId(), fixture.accountId(), inventory.definitions(session));
            assertEquals(2, loaded.row(ore).quantity());
        } finally {
            api.closeCharacterRuntime(fixture.accountId(), newLease);
        }
    }

    private void open(String username) throws Exception {
        open(username, false);
    }

    private void open(String username, boolean protectedEquipment) throws Exception {
        MinecraftServer.init();
        Path root = temporary.getRoot().toPath();
        ore = fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 5);
        UUID instance = UUID.randomUUID();
        blade = fixture.addEquipment(Kind.HOTBAR, 3, instance, null);
        if (protectedEquipment) fixture.markEquipmentProtected(instance);
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterData();
        masters.refresh();
        inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), username));
        session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), masters.snapshot()).state();
        session.joining = false;
        session.guiPackReady = !BedrockInventoryBridge.isBedrock(player);
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
        var loaded = inventory.store.load(player.getUuid(), session.leaseAccount, masters.snapshot());
        session.inventory.initialize(loaded);
        session.character = session.inventory.view().project(session.character);
        session.character.apply(player, false);
        inventory.menus.projectBag(player,
                InventoryActions.inventoryData(session.inventory.view(), masters.snapshot(), session, session.character));
        trash = new TrashActions(api, sessions, inventory);
        MinecraftServer.getGlobalEventHandler().addListener(InventoryCloseEvent.class, trash::close);
        trash.open(player);
        assertTrue(trash.isOpen(player));
        if (!BedrockInventoryBridge.isBedrock(player))
            assertEquals("ゴミ箱 1/1", PlainTextComponentSerializer.plainText().serialize(
                    ((ActionMenu) player.getOpenInventory()).getTitle()));
    }

    private void clickTop(Click click) {
        click(player.getOpenInventory(), click);
    }

    private void clickBottom(Click click) {
        click(player.getInventory(), click);
    }

    private void click(AbstractInventory target, Click click) {
        var event = new InventoryPreClickEvent(target, player, click);
        assertTrue(trash.click(event));
        assertTrue(event.isCancelled());
    }
}
