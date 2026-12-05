package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.character.CharacterLoad;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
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
import net.minestom.server.inventory.InventoryType;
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
        var storage = new StorageActions(api, definitions, sessions, inventory);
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

        fixture.loseNextAcknowledgement();
        click(player.getInventory(), 9);
        click(player.getInventory(), 9);
        awaitSave();
        assertEquals(2, fixture.postCount());
        assertEquals(1, fixture.commitCount());
        assertEquals(2, player.getInventory().getItemStack(9).amount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));

        click(player.getInventory(), 2);
        awaitSave();
        assertEquals(2, fixture.commitCount());
        assertEquals("STORAGE", soleEquipment().inventory());
        assertNull(player.getInventory().getItemStack(2).getTag(PROJECTED_INSTANCE));

        click(player.getOpenInventory(), 1);
        awaitSave();
        assertEquals(3, fixture.commitCount());
        assertEquals("BAG", soleEquipment().inventory());

        click(player.getOpenInventory(), 0);
        drainRequests();
        player.closeInventory();
        nextTick();
        assertNull(player.getOpenInventory());
        assertEquals(4, fixture.commitCount());
        assertEquals(5, fixture.postCount());

        Player oldPlayer = player;
        UUID retiredLease = sessions.remove(oldPlayer).leaseId;
        inventory.menus.forget(oldPlayer);
        oldPlayer.remove();
        join();
        assertNotEquals(retiredLease, sessions.get(player).leaseId);
        openVault();
        assertEquals(3, count("BAG", StorageTransportFixture.ORE));
        assertEquals(0, count("STORAGE", StorageTransportFixture.ORE));
        var roundTrip = soleEquipment();
        assertEquals("BAG", roundTrip.inventory());
        assertEquals(1, roundTrip.quantity());
        assertEquals(equipment, roundTrip.instanceId());
        assertEquals(3, player.getInventory().getItemStack(9).amount());
    }

    @Test
    public void reopeningTheNpcRecoversACommittedDepositWhenBothRepliesAreLost() throws Exception {
        openVault();
        var session = sessions.get(player);
        fixture.loseNextAcknowledgementAndLookup();

        click(player.getInventory(), 9);
        awaitSave();
        assertTrue(session.uncertainInventory);
        assertNull(player.getOpenInventory());
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.probeCount());
        assertEquals(1, fixture.commitCount());

        openVault();
        assertFalse(session.uncertainInventory);
        assertEquals(2, player.getInventory().getItemStack(9).amount());
        assertEquals(1, player.getOpenInventory().getItemStack(0).amount());
        assertEquals(2, count("BAG", StorageTransportFixture.ORE));
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.commitCount());
    }

    @Test
    public void storageRecoveryDoesNotCloseANewerBedrockPageOrMoveEquipmentTwice() throws Exception {
        Player first = player;
        var firstSession = sessions.remove(first);
        firstSession.closeLease(api);
        first.remove();
        join(".StorageFixture");
        openVault();
        assertTrue(BedrockInventoryBridge.isBedrock(player));
        var physical = player.getOpenInventory();
        var original = BedrockInventoryBridge.page(physical);
        var session = sessions.get(player);
        fixture.loseNextAcknowledgementAndLookup();

        click(player.getInventory(), 2);
        drainRequests();
        assertTrue(session.uncertainInventory);
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.probeCount());
        assertEquals(1, fixture.commitCount());

        var settings = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("設定"));
        assertSame(physical, BedrockInventoryBridge.open(player, settings));
        assertNotSame(original, BedrockInventoryBridge.page(physical));
        nextTick();

        assertSame(physical, player.getOpenInventory());
        assertSame(settings, BedrockInventoryBridge.page(physical));
        assertTrue(session.uncertainInventory);

        openVault();
        assertFalse(session.uncertainInventory);
        var recovered = soleEquipment();
        assertEquals("STORAGE", recovered.inventory());
        assertEquals(1, recovered.quantity());
        assertEquals(1, player.getOpenInventory().getItemStack(0).amount());
        assertNull(player.getInventory().getItemStack(2).getTag(PROJECTED_INSTANCE));
        assertEquals(3, count("BAG", StorageTransportFixture.ORE));
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.commitCount());

        click(player.getOpenInventory(), 0);
        awaitSave();
        var withdrawn = soleEquipment();
        assertEquals("BAG", withdrawn.inventory());
        assertEquals(1, withdrawn.quantity());
        // BAGの2番目は下段の表示枠10。固有IDはアイコンではなく版付き行に保持する。
        assertEquals(Integer.valueOf(2), withdrawn.slot());
        var source = inventory.menus.storageSource(player, 10);
        assertNotNull(source);
        assertEquals(equipment, source.instanceId());
        assertEquals(2, fixture.commitCount());
    }

    private void join() throws Exception {
        join("StorageFixture");
    }

    private void join(String name) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), name));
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
