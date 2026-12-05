package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.feature.user.UserAccess;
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
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.listener.TabCompleteListener;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ItemCommandsTest {
    private static final String PUBLISHED_ITEM = "fixture-amber";
    private static final String BLADE_NAME = "Training Sword";

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void numericPlayerNamesAndMultiWordItemNamesStayUnambiguous() {
        String name = "[装備]アストラ 長剣";
        assertEquals(new ItemCommandInput.Grant(name, 1, null),
                ItemCommandInput.grant(ItemCommandInput.words(name), name::equals, "123"::equals));
        assertEquals(new ItemCommandInput.Grant(name, 2, "123"),
                ItemCommandInput.grant(ItemCommandInput.words(name + " 2 123"), name::equals, "123"::equals));
        assertEquals(new ItemCommandInput.Grant(name, 2, "123"),
                ItemCommandInput.grant(ItemCommandInput.words(name + " 2 123"), name::equals, ignored -> false));
        assertEquals(new ItemCommandInput.Grant(name, 123, null),
                ItemCommandInput.grant(ItemCommandInput.words(name + " 123"), name::equals, "123"::equals));
        assertNull(ItemCommandInput.grant(ItemCommandInput.words(name + " -1 123"), name::equals, "123"::equals));
        assertEquals(new ItemCommandInput.Enhance("[7] アストラ 長剣", "+3", "123"),
                ItemCommandInput.enhance(ItemCommandInput.words("[7] アストラ 長剣 +3 123"), "123"::equals));
    }

    @Test
    public void registeredCommandUsesLivePermissionAndSavesTheGrantedQuantity() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 2);
        Path root = temporary.getRoot().toPath();
        AstralApi api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterData();
        var definitions = masters.refresh();
        var sessions = new PlayerSessions();
        var inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var player = player(fixture);
        try {
            var session = join(fixture, api, definitions, sessions, inventory, player);

            var access = access(root, api);
            ItemCommands.register(sessions, api, masters, inventory, null, null, new AdminCommandAccess(api, sessions, access), null);
            var manager = MinecraftServer.getCommandManager();
            String command = "item get " + StorageTransportFixture.ORE + " 3";
            assertTrue(suggestions(player, "/item get ").isEmpty());
            manager.execute(player, command);
            drain(sessions, session);
            assertEquals(0, fixture.commitCount());

            fixture.setAdministrator(true);
            manager.execute(player, command);
            drain(sessions, session);
            drain(sessions, session);
            assertEquals(List.of("load", "get"), suggestions(player, "/item "));
            assertTrue(suggestions(player, "/item GET fixture-").contains("get " + StorageTransportFixture.ORE));
            assertTrue(suggestions(player, "/item get " + StorageTransportFixture.ORE + " ")
                    .contains("get " + StorageTransportFixture.ORE + " 64"));
            assertEquals(1, fixture.commitCount());

            fixture.setAdministrator(false);
            manager.execute(player, command);
            drain(sessions, session);
            assertTrue(suggestions(player, "/item get ").isEmpty());
            assertFalse(access.maySuggest(player.getUuid(), false));
            assertEquals(1, fixture.commitCount());
            assertEquals(5, inventory.store.load(player.getUuid(), session.leaseAccount, definitions)
                    .container("BAG").rows().getFirst().quantity());
        } finally {
            shutdown(api, sessions, player);
        }
    }

    @Test
    public void newlyPublishedItemReloadsTheConnectedCharactersDefinitionsBeforeGranting() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var existingRow = fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 2);
        fixture.setAdministrator(true);
        var root = temporary.getRoot().toPath();
        var api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        var published = new AtomicBoolean();
        var masters = publishableMaster(published);
        var joinedDefinitions = masters.refresh();
        var sessions = new PlayerSessions();
        var inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var refreshed = new AtomicInteger();
        var savesAtReload = new AtomicInteger(-1);
        var transfers = new LobbyTransfers(api, sessions, null, inventory, root);
        var profiles = new PlayerProfiles(api, masters, inventory, sessions, null, transfers,
                new TrashActions(api, sessions, inventory), ignored -> {}, ignored -> {
                    refreshed.incrementAndGet();
                    savesAtReload.set(fixture.commitCount());
                });
        var player = player(fixture);
        try (var masterUpdates = Executors.newSingleThreadScheduledExecutor()) {
            var session = join(fixture, api, joinedDefinitions, sessions, inventory, player);
            ItemCommands.register(sessions, api, masters, inventory, null, profiles,
                    new AdminCommandAccess(api, sessions, access(root, api)), masterUpdates);
            var commands = MinecraftServer.getCommandManager();
            assertNull(joinedDefinitions.item(PUBLISHED_ITEM));

            published.set(true);
            commands.execute(player, "item load " + PUBLISHED_ITEM);
            drain(sessions, session);
            masterUpdates.submit(() -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
            var currentDefinitions = masters.snapshot();
            assertNotNull(currentDefinitions.item(PUBLISHED_ITEM));
            assertSame(joinedDefinitions, session.inventoryDefinitions);
            assertEquals(0, fixture.commitCount());

            commands.execute(player, "item get " + PUBLISHED_ITEM + " 3");
            drain(sessions, session);
            drain(sessions, session);
            drain(sessions, session);
            drain(sessions, session);

            assertEquals(1, refreshed.get());
            assertEquals(0, savesAtReload.get());
            assertFalse(session.reloading);
            assertSame(currentDefinitions, session.inventoryDefinitions);
            assertEquals(fixture.accountId(), session.character.accountId());
            assertEquals(1, fixture.commitCount());
            var stored = inventory.store.load(player.getUuid(), fixture.accountId(), currentDefinitions);
            assertEquals(2, stored.row(existingRow).quantity());
            var newRow = stored.container("BAG").rows().stream()
                    .filter(row -> PUBLISHED_ITEM.equals(row.itemId())).findFirst().orElseThrow();
            assertEquals(3, newRow.quantity());
        } finally {
            shutdown(api, sessions, player);
        }
    }

    @Test
    public void enhanceByNameUsesTheVisibleEquipmentWhenAnEarlierCopyIsOffScreen() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        fixture.setAdministrator(true);
        var hidden = UUID.randomUUID();
        var visible = UUID.randomUUID();
        fixture.addEquipment(Kind.BAG, 1, hidden, null);
        fixture.setEquipmentDurability(hidden, 20, 15);
        for (int slot = 2; slot < 9; slot++) fixture.addItem(Kind.BAG, slot, StorageTransportFixture.ORE, 1);
        fixture.addEquipment(Kind.BAG, 9, visible, null);
        fixture.setEquipmentDurability(visible, 20, 15);
        var root = temporary.getRoot().toPath();
        var api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        var masters = publishableMaster(new AtomicBoolean());
        var definitions = masters.refresh();
        var sessions = new PlayerSessions();
        var inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var player = player(fixture);
        try {
            var session = join(fixture, api, definitions, sessions, inventory, player);
            var access = access(root, api);
            ItemCommands.register(sessions, api, masters, inventory, null, null, new AdminCommandAccess(api, sessions, access), null);
            inventory.menus.projectBag(player,
                    InventoryActions.inventoryData(session.inventory.view(), definitions, session, session.character));
            int bagScrollDown = 35;
            assertTrue(inventory.menus.clickNative(player, bagScrollDown));

            MinecraftServer.getCommandManager().execute(player, "enhance " + BLADE_NAME + " +1");
            drain(sessions, session);
            drain(sessions, session);

            assertEquals(1, fixture.commitCount());
            var updated = inventory.store.load(player.getUuid(), fixture.accountId(), definitions);
            assertEquals(15, updated.equipmentInstance(hidden).get("durabilityValue").getAsInt());
            assertEquals(1, updated.equipmentInstance(visible).get("enhanceLevel").getAsInt());
            assertEquals(17, updated.equipmentInstance(visible).get("durabilityValue").getAsInt());
        } finally {
            shutdown(api, sessions, player);
        }
    }

    private static MasterData publishableMaster(AtomicBoolean published) {
        var initial = UUID.randomUUID();
        var latest = UUID.randomUUID();
        return new MasterData(path -> {
            boolean wasPublished = published.get();
            if (path.equals("master-data/health")) {
                return JsonParser.parseString("""
                        {"lastSeedRunId":"%s","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z"}
                        """.formatted(wasPublished ? latest : initial));
            }
            if (path.equals("master-data/runtime-filebase"))
                return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
            if (path.equals("Mob?category=NPC")) return new JsonArray();
            var rows = new JsonArray();
            if (path.startsWith("Item/details?")) {
                rows.add(itemMaster(StorageTransportFixture.ORE));
                rows.add(JsonParser.parseString("""
                        {"master":{"schemaVersion":1,"id":"%s","name":"%s","category":"equipment",
                          "icon":"minecraft:iron_sword","maxStack":1,"equipment":{"slot":"MAIN_HAND",
                          "enhance":{"maxLevel":1,"levels":[{"level":1,"durabilityBonus":2}]}}}}
                        """.formatted(StorageTransportFixture.BLADE, BLADE_NAME)));
                if (wasPublished) rows.add(itemMaster(PUBLISHED_ITEM));
            } else if (path.startsWith("Class/details?")) {
                rows.add(JsonParser.parseString("""
                        {"master":{"schemaVersion":1,"id":"test","name":"確認用","baseStats":[],"growthPerLevel":[]}}
                        """));
            } else if (!path.startsWith("Skill/details?")) {
                throw new AssertionError("想定外の模擬マスター要求 " + path);
            }
            var page = new JsonObject();
            page.addProperty("generation", wasPublished ? "published" : "initial");
            page.addProperty("total", rows.size());
            page.add("items", rows);
            return page;
        });
    }

    private static JsonObject itemMaster(String id) {
        return JsonParser.parseString("""
                {"master":{"schemaVersion":1,"id":"%1$s","name":"%1$s","category":"consumable","maxStack":64}}
                """.formatted(id)).getAsJsonObject();
    }

    private static PlayerSessions.Session join(StorageTransportFixture fixture, AstralApi api,
            MasterData.Snapshot definitions, PlayerSessions sessions, InventoryActions inventory, Player player)
            throws Exception {
        var session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), definitions).state();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
        session.inventoryDefinitions = definitions;
        session.inventory.initialize(inventory.store.load(player.getUuid(), session.leaseAccount, definitions), true);
        return session;
    }

    private static void shutdown(AstralApi api, PlayerSessions sessions, Player player) {
        sessions.shutdown(connected -> {
            var session = sessions.remove(connected);
            if (session != null) session.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        api.stopCharacterRuntime();
        player.remove();
    }

    private static UserAccess access(Path root, AstralApi api) throws Exception {
        Files.copy(Path.of("config/lang/user-management-ja.json"), root.resolve("config/lang/user-management-ja.json"));
        return new UserAccess(root, api);
    }

    private static Player player(StorageTransportFixture fixture) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(fixture.playerId(), "ItemFixture"));
    }

    private static List<String> suggestions(Player player, String input) {
        var suggestions = TabCompleteListener.getSuggestion(player, input);
        return suggestions == null ? List.of()
                : suggestions.getEntries().stream().map(SuggestionEntry::getEntry).toList();
    }

    private static void drain(PlayerSessions sessions, PlayerSessions.Session session) throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }
}
