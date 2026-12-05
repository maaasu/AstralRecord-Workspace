package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.character.CharacterLoad;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.item.ItemAdminMenu;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.Tag;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class StorageIntegrationTest {
    private static final Pos NPC_POSITION = new Pos(8.5, 64, 8.5);
    private static final Pos PLAYER_POSITION = new Pos(8.5, 64, 10.75);
    private static final Tag<String> PROJECTED_INSTANCE = Tag.String("astralrecord.instance");

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final UUID equipment = UUID.randomUUID();
    private final PlayerSessions sessions = new PlayerSessions();
    private AstralApi api;
    private MasterData definitions;
    private InventoryActions inventory;
    private InstanceContainer instance;
    private Entity npc;
    private Player player;

    @Before
    public void setup() throws Exception {
        MinecraftServer.init();
        Path root = temporary.getRoot().toPath();
        fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        fixture.addEquipment(Kind.HOTBAR, 3, equipment, "{\"fixtureMark\":6}");
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        definitions = StorageTransportFixture.masterData();
        definitions.refresh();
        inventory = new InventoryActions(root, api, definitions, sessions, new PlayerMenus(api, sessions, null, null));
        var storage = new StorageActions(api, sessions, inventory);
        GameEvents.inventory(sessions, inventory.menus, storage);

        // 地形とソケットを使わず、一チャンクの中で同じNPC当たり判定を利用する。
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        npc = new Entity(EntityType.INTERACTION);
        var hitbox = (InteractionMeta) npc.getEntityMeta();
        hitbox.setWidth(1);
        hitbox.setHeight(1);
        npc.setNoGravity(true);
        npc.setHasPhysics(false);
        npc.setInstance(instance, NPC_POSITION).get(5, TimeUnit.SECONDS);
        JsonObject npcDefinition = new JsonObject();
        npcDefinition.addProperty("template", "storage");
        GameEvents.storage(storage, target -> target == npc ? npcDefinition : null);
        join();
    }

    @After
    public void cleanup() {
        sessions.shutdown(connection -> {
            var session = sessions.remove(connection);
            if (session != null) session.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
        if (player != null) player.remove();
        if (npc != null) npc.remove();
        if (instance != null) MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test
    public void bagArrowsWorkInItemAdminAndDoNotAlsoSelectUpperSlots() throws Exception {
        for (int slot = 2; slot <= 25; slot++) {
            fixture.addItem(Kind.BAG, slot, StorageTransportFixture.ORE, slot == 9 ? 7 : 1);
        }
        inventory.menus.refreshInventory(player);
        awaitSave();
        ItemAdminMenu.open(player, api.messages(), "ja", List.of(), (item, amount) -> fail("配布は実行されません"));
        var menu = player.getOpenInventory();
        assertNotNull(menu);
        assertEquals(3, player.getInventory().getItemStack(9).amount());

        click(player.getInventory(), 35);
        assertSame(menu, player.getOpenInventory());
        assertEquals(7, player.getInventory().getItemStack(9).amount());
        var up = new InventoryPreClickEvent(player.getInventory(), player, new Click.LeftShift(17));
        EventDispatcher.call(up);
        assertTrue(up.isCancelled());
        assertEquals(3, player.getInventory().getItemStack(9).amount());
        click(menu, 35);
        assertSame(menu, player.getOpenInventory());
        assertEquals(3, player.getInventory().getItemStack(9).amount());
    }

    @Test
    public void npcAndNativeInventoryRoundTripKeepTheSameEquipmentAfterRejoining() throws Exception {
        interact(PlayerHand.OFF);
        assertNull(player.getOpenInventory());
        player.setView(0, 0);
        interact(PlayerHand.MAIN);
        assertNull(player.getOpenInventory());
        lookAtNpc();
        instance.setBlock(8, 64, 9, Block.STONE);
        instance.setBlock(8, 65, 9, Block.STONE);
        interact(PlayerHand.MAIN);
        assertNull(player.getOpenInventory());
        instance.setBlock(8, 64, 9, Block.AIR);
        instance.setBlock(8, 65, 9, Block.AIR);
        openVault();
        assertEquals(3, player.getInventory().getItemStack(9).amount());
        assertEquals(equipment.toString(), player.getInventory().getItemStack(2).getTag(PROJECTED_INSTANCE));

        int reads = fixture.inventoryReadCount();
        fixture.loseNextAcknowledgement();
        click(player.getInventory(), 9);
        click(player.getInventory(), 9);
        assertEquals(1, player.getInventory().getItemStack(9).amount());
        assertEquals(2, player.getOpenInventory().getItemStack(0).amount());

        click(player.getInventory(), 2);
        assertNull(player.getInventory().getItemStack(2).getTag(PROJECTED_INSTANCE));

        click(player.getOpenInventory(), 1);
        assertEquals(equipment, inventory.menus.storageSource(player, 10).instanceId());
        assertEquals(reads, fixture.inventoryReadCount());
        assertEquals(0, fixture.postCount());

        closeVault();
        assertNull(player.getOpenInventory());
        assertEquals(1, fixture.commitCount());
        assertEquals(2, fixture.postCount());
        assertEquals(2, count("STORAGE", StorageTransportFixture.ORE));

        Player oldPlayer = player;
        UUID retiredLease = sessions.remove(oldPlayer).leaseId;
        inventory.menus.forget(oldPlayer);
        oldPlayer.remove();
        join();
        assertNotEquals(retiredLease, sessions.get(player).leaseId);
        openVault();
        assertEquals(1, player.getInventory().getItemStack(9).amount());
        assertEquals(equipment, inventory.menus.storageSource(player, 10).instanceId());
        click(player.getOpenInventory(), 0);
        click(player.getOpenInventory(), 0);
        assertEquals(1, fixture.commitCount());
        assertEquals(3, player.getInventory().getItemStack(9).amount());
        closeVault();
        assertEquals(2, fixture.commitCount());
        assertEquals(3, fixture.postCount());
        assertEquals(3, count("BAG", StorageTransportFixture.ORE));
        assertEquals(0, count("STORAGE", StorageTransportFixture.ORE));
        var roundTrip = soleEquipment();
        assertEquals("BAG", roundTrip.inventory());
        assertEquals(1, roundTrip.quantity());
        assertEquals(equipment, roundTrip.instanceId());
        assertEquals(3, player.getInventory().getItemStack(9).amount());
    }

    @Test
    public void reopeningKeepsTheLocalDepositAndClosingRetriesTheSameSaveAfterLostReplies() throws Exception {
        openVault();
        fixture.loseNextAcknowledgementAndLookup();

        click(player.getInventory(), 9);
        int reads = fixture.inventoryReadCount();
        closeVault();
        assertNull(player.getOpenInventory());
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.probeCount());
        assertEquals(1, fixture.commitCount());

        openVault();
        assertEquals(2, player.getInventory().getItemStack(9).amount());
        assertEquals(1, player.getOpenInventory().getItemStack(0).amount());
        assertEquals(reads, fixture.inventoryReadCount());
        closeVault();
        assertEquals(2, count("BAG", StorageTransportFixture.ORE));
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(1, fixture.postCount());
        assertEquals(2, fixture.probeCount());
        assertEquals(1, fixture.commitCount());
    }

    @Test
    public void shutdownWaitsForDepartingInventoryAndRecoversTheSameReceipt() throws Exception {
        openVault();
        click(player.getInventory(), 9);
        fixture.loseNextAcknowledgementAndLookup();

        Path root = temporary.getRoot().toPath();
        Files.copy(Path.of("config/lang/login-ja.json"), root.resolve("config/lang/login-ja.json"));
        var transfers = new LobbyTransfers(api, sessions, new LoginPresentation(root), inventory);
        var gate = new CountDownLatch(1);
        assertTrue(sessions.submit(sessions.get(player), () -> {
            try {
                if (!gate.await(5, TimeUnit.SECONDS)) fail("退出前の処理を待機できませんでした");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }));
        var departed = transfers.endSession(player);
        var shutdown = CompletableFuture.supplyAsync(transfers::prepareShutdown);
        try {
            assertThrows(TimeoutException.class, () -> shutdown.get(200, TimeUnit.MILLISECONDS));
            assertFalse(departed.isDone());
        } finally {
            gate.countDown();
        }
        assertTrue(shutdown.get(5, TimeUnit.SECONDS));
        assertEquals(1, fixture.postCount());
        assertEquals(2, fixture.probeCount());
        assertEquals(1, fixture.commitCount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
    }

    private void join() throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), "StorageFixture"));
        player.setRespawnPoint(PLAYER_POSITION);
        player.setInstance(instance, PLAYER_POSITION).get(5, TimeUnit.SECONDS);
        lookAtNpc();
        var session = sessions.begin(player);
        session.character = character();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
    }

    private void lookAtNpc() {
        var eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        var direction = eye.withLookAt(NPC_POSITION.add(0, 0.5, 0));
        player.setView(direction.yaw(), direction.pitch());
    }

    private void interact(PlayerHand hand) {
        EventDispatcher.call(new PlayerEntityInteractEvent(player, npc, hand, Vec.ZERO));
    }

    private void openVault() throws Exception {
        interact(PlayerHand.MAIN);
        awaitSave();
        assertNotNull("倉庫画面を開けませんでした", player.getOpenInventory());
    }

    private void click(AbstractInventory target, int slot) {
        var event = new InventoryPreClickEvent(target, player, new Click.Left(slot));
        EventDispatcher.call(event);
        assertTrue("倉庫のクリックは通常の所持品移動にも渡さない", event.isCancelled());
    }

    private void closeVault() throws Exception {
        player.closeInventory(true, player.getOpenInventory().getWindowId());
        awaitSave();
    }

    private void awaitSave() throws Exception {
        drainRequests();
        nextTick();
    }

    private void drainRequests() throws Exception {
        sessions.finish(sessions.get(player), () -> {}).get(5, TimeUnit.SECONDS);
    }

    private static void nextTick() {
        MinecraftServer.getSchedulerManager().processTick();
    }

    private CharacterState character() throws Exception {
        var loaded = api.loadCharacter(player.getUuid(), definitions.snapshot());
        assertEquals(CharacterLoad.Status.READY, loaded.status());
        return loaded.state();
    }

    private long count(String inventoryName, String itemId) throws Exception {
        return character().entries().stream().filter(row -> inventoryName.equals(row.inventory())
                && itemId.equals(row.itemId())).mapToLong(CharacterState.Entry::quantity).sum();
    }

    private CharacterState.Entry soleEquipment() throws Exception {
        List<CharacterState.Entry> rows = character().entries().stream()
                .filter(row -> StorageTransportFixture.BLADE.equals(row.itemId())).toList();
        assertEquals(1, rows.size());
        assertEquals(equipment, rows.getFirst().instanceId());
        return rows.getFirst();
    }
}
