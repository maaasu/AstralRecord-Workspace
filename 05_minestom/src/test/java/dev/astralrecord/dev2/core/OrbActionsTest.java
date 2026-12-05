package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.orb.OrbPayments;
import dev.astralrecord.dev2.feature.orb.OrbRules;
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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class OrbActionsTest {
    private static final String ORB = "fixture-enhance-orb";
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private final PlayerSessions sessions = new PlayerSessions();
    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final UUID instance = UUID.randomUUID();
    private AstralApi api;
    private Player player;

    @After
    public void close() {
        sessions.shutdown(connection -> {
            var session = sessions.remove(connection);
            if (session != null) session.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (player != null) player.remove();
        if (api != null) api.stopCharacterRuntime();
    }

    @Test
    public void normalInventoryOpensOrbListAndEquipmentSelectionWithoutPerClickApiCalls() throws Exception {
        MinecraftServer.init();
        Path root = temporary.getRoot().toPath();
        fixture.addItem(Kind.BAG, 1, ORB, 2);
        fixture.addItem(Kind.BAG, 2, OrbRules.BOOST_ITEM, 25);
        var storedOrb = fixture.addItem(Kind.STORAGE, 1, ORB, 2);
        fixture.addItem(Kind.CURRENCY, null, OrbRules.REMOTE_TOKEN, 1);
        fixture.addEquipment(Kind.HOTBAR, 3, instance, null);
        fixture.setEquipmentDurability(instance, 100, 40);
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        var definitions = definitions();
        var snapshot = definitions.refresh();
        var navigation = new PlayerMenus(api, sessions, null, null);
        var inventory = new InventoryActions(root, api, definitions, sessions, navigation);
        var orbs = new OrbActions(api, sessions, inventory);
        navigation.itemMenus(ignored -> {}, orbs::open, (ignored, back) -> {});
        var storage = new StorageActions(api, sessions, inventory);
        GameEvents.inventory(sessions, inventory.menus, storage, event -> false, event -> {}, orbs::click, event -> false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), ".OrbFixture"));
        var session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), snapshot).state();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
        session.inventory.initialize(inventory.store.load(player.getUuid(), session.leaseAccount, snapshot));
        session.character = session.inventory.view().project(session.character);
        session.character.apply(player, false);
        inventory.menus.projectBag(player, InventoryActions.inventoryData(
                session.inventory.view(), snapshot, session, session.character));
        int reads = fixture.inventoryReadCount();

        click(player.getInventory(), new Click.Left(26));
        var window = player.getOpenInventory();
        assertNotNull(window);
        assertEquals("インベントリ内のオーブ", title());
        assertNotNull(inventory.menus.storageSource(player, 9));
        click(player.getInventory(), new Click.Left(35));
        assertSame(window, player.getOpenInventory());
        assertNull(inventory.menus.storageSource(player, 9));
        click(player.getInventory(), new Click.Right(17));
        assertNotNull(inventory.menus.storageSource(player, 9));
        click(window, new Click.Left(51));
        assertSame(window, player.getOpenInventory());
        assertEquals("ストレージ内のオーブ", title());
        click(window, new Click.Right(10));
        assertEquals(1, session.inventory.view().row(storedOrb).quantity());
        assertEquals(3, OrbPayments.owned(session.inventory.view(), ORB));

        player.closeInventory();
        click(player.getInventory(), new Click.Left(9));
        assertEquals("オーブ対象一覧", title());
        click(player.getOpenInventory(), new Click.LeftShift(52));
        assertEquals(20, player.getOpenInventory().getItemStack(52).amount());
        click(player.getOpenInventory(), new Click.RightShift(52));
        assertEquals(1, player.getOpenInventory().getItemStack(52).amount());
        click(player.getOpenInventory(), new Click.Left(0));
        assertEquals(1, OrbRules.number(session.inventory.view().equipmentInstance(instance), "enhanceLevel"));
        assertEquals(2, OrbPayments.owned(session.inventory.view(), ORB));
        assertTrue(session.inventory.dirty());
        assertEquals(reads, fixture.inventoryReadCount());
        assertEquals(0, fixture.postCount());
    }

    private void click(AbstractInventory inventory, Click click) {
        var event = new InventoryPreClickEvent(inventory, player, click);
        EventDispatcher.call(event);
        assertTrue(event.isCancelled());
    }

    private String title() {
        var menu = (ActionMenu) BedrockInventoryBridge.page(player.getOpenInventory());
        return PlainTextComponentSerializer.plainText().serialize(menu.getTitle());
    }

    private static MasterData definitions() {
        var seed = UUID.randomUUID();
        return new MasterData(path -> {
            String json;
            if (path.startsWith("Class/details")) json = """
                    {"generation":"test","total":1,"items":[{"master":
                    {"schemaVersion":1,"id":"test","name":"Class","baseStats":[],"growthPerLevel":[]}}]}
                    """;
            else if (path.startsWith("Item/details")) json = """
                    {"generation":"test","total":3,"items":[{"master":
                    {"schemaVersion":1,"id":"%s","name":"Orb","category":"orb","icon":"AMETHYST_SHARD","maxStack":64,
                    "orb":{"effect":{"type":"ENHANCE","targetSlots":["WEAPON"],"rank":0}}}},
                    {"master":{"schemaVersion":1,"id":"%s","name":"Blackstone","category":"orb","icon":"COAL",
                    "maxStack":64,"orb":{"effect":{"type":"ENHANCE_BOOST"}}}},
                    {"master":{"schemaVersion":1,"id":"%s","name":"Blade","category":"equipment","maxStack":1,
                    "equipment":{"slot":"WEAPON","stats":[],"enhance":{"maxLevel":1,
                    "levels":[{"level":1,"successRate":1}]}}}}]}
                    """.formatted(ORB, OrbRules.BOOST_ITEM, StorageTransportFixture.BLADE);
            else if (path.startsWith("Skill/details")) json = """
                    {"generation":"test","total":0,"items":[]}
                    """;
            else if (path.equals("master-data/health")) json = """
                    {"lastSeedRunStatus":"SUCCEEDED","lastSeedRunId":"%s","lastSucceededAt":"2026-12-05T00:00:00"}
                    """.formatted(seed);
            else if (path.equals("master-data/runtime-filebase")) json = "{\"schemaVersion\":1,\"files\":[]}";
            else if (path.equals("Mob?category=NPC")) return new JsonArray();
            else throw new AssertionError(path);
            return JsonParser.parseString(json);
        });
    }
}
