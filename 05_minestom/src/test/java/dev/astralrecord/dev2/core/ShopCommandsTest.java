package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ShopCommandsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final PlayerSessions sessions = new PlayerSessions();
    private AstralApi api;
    private InstanceContainer instance;
    private Player player;
    private PlayerSessions.Session session;
    private ShopCommands commands;
    private final List<String> sounds = new java.util.ArrayList<>();

    private void setup(String name) throws Exception {
        MinecraftServer.init();
        var root = temporary.getRoot().toPath();
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        var masters = shopMaster();
        var definitions = masters.refresh();
        var inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        commands = new ShopCommands(api, sessions, new EconomySettlement(api, sessions, inventory, ignored -> {}));
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket sound)
                    sounds.add(sound.soundEvent().key().asString());
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), name));
        player.setInstance(instance, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), definitions).state();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
        session.inventoryDefinitions = definitions;
    }

    @After public void cleanup() {
        sessions.shutdown(connection -> {
            var connected = sessions.remove(connection);
            if (connected != null) connected.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
        if (player != null) player.remove();
        if (instance != null) MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test public void javaShopSwitchingAndLateReply() throws Exception {
        checkShop("Java");
    }

    @Test public void bedrockShopSwitchingAndLateReply() throws Exception {
        checkShop(".Bedrock");
    }

    @Test public void bedrockShopPagesAndQuantityFeedbackUseOldCuesWithoutPurchase() throws Exception {
        setup(".Bedrock");
        commands.openFromNpc(player, "audio_sample", () -> true);
        finishTick();
        var display = player.getOpenInventory();
        assertNotNull(display);
        assertSame(display, use(53));
        assertSame(display, use(10));
        assertSame(display, use(16));
        assertSame(display, use(22));
        assertSame(display, use(18));
        assertEquals(List.of("minecraft:block.chest.open", "minecraft:item.book.page_turn",
                "minecraft:ui.button.click", "minecraft:ui.button.click", "minecraft:block.note_block.bass",
                "minecraft:ui.button.click"), sounds);
        assertEquals(0, fixture.postCount());
    }

    @Test public void shopPurchaseSendsExactlyOneCustomCueWithoutNeedingGuiArt() throws Exception {
        setup("Java");
        dev.astralrecord.dev2.shared.gui.GuiSound.applied(player, true);
        assertFalse(session.guiPackReady);
        commands.openFromNpc(player, "audio_sample", () -> true);
        finishTick();
        assertNotNull(player.getOpenInventory());
        use(53);
        use(11);
        sounds.clear();
        var confirmation = player.getOpenInventory();
        assertSame(confirmation, use(22));
        var pending = confirmation.getItemStack(22);
        assertEquals(Material.CLOCK, pending.material());
        assertEquals(910002f, pending.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
        assertEquals("処理中...", PlainTextComponentSerializer.plainText()
                .serialize(pending.get(DataComponents.CUSTOM_NAME)));
        assertSame(confirmation, use(22));
        finishTick();
        assertEquals(List.of("astralrecord:gui.purchase"), sounds);
        assertNotEquals(Material.CLOCK, player.getOpenInventory().getItemStack(22).material());
    }

    @Test public void refusedPurchaseRestoresBuyButtonOnTheSameBedrockChest() throws Exception {
        setup(".Bedrock");
        commands.openFromNpc(player, "audio_sample", () -> true);
        finishTick();
        use(53);
        use(11);
        var confirmation = player.getOpenInventory();
        var original = confirmation.getItemStack(22);
        assertEquals(Material.GREEN_TERRACOTTA, original.material());
        int writes = fixture.postCount();

        session.economyBusy = true;
        try {
            assertSame(confirmation, use(22));
            assertEquals(original, confirmation.getItemStack(22));
            assertEquals(writes, fixture.postCount());
        } finally {
            session.economyBusy = false;
        }
        assertSame(confirmation, use(22));
        assertEquals(Material.CLOCK, confirmation.getItemStack(22).material());
        finishTick();
        assertNotEquals(Material.CLOCK, confirmation.getItemStack(22).material());
    }

    private net.minestom.server.inventory.AbstractInventory use(int slot) {
        ActionMenu.click(new net.minestom.server.event.inventory.InventoryPreClickEvent(
                player.getOpenInventory(), player, new net.minestom.server.inventory.click.Click.Left(slot)));
        return player.getOpenInventory();
    }

    private void checkShop(String name) throws Exception {
        setup(name);
        commands.openFromNpc(player, "first", () -> true);
        BedrockInventoryBridge.open(player, new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("別画面")));
        assertNotNull(player.getOpenInventory());
        player.closeInventory();
        assertNull(player.getOpenInventory());
        finishTick();
        assertNull(player.getOpenInventory());
        assertFalse(sounds.contains("minecraft:block.chest.open"));

        // 新規入場時と同じく、2回の表示要求が所持品読み込みを待つ状態にする。
        session.inventory.initialize(null, false);
        commands.openFromNpc(player, "first", () -> true);
        commands.openFromNpc(player, "second", () -> true);
        finishTick();
        var display = player.getOpenInventory();
        assertNotNull(display);
        var logical = (ActionMenu) BedrockInventoryBridge.page(display);
        assertEquals("二番目", PlainTextComponentSerializer.plainText().serialize(logical.getTitle()));
        assertEquals(List.of("minecraft:block.chest.open"), sounds);
        player.closeInventory();
        assertNull(player.getOpenInventory());
    }

    @Test public void leavingTheShopNpcWhileLoadingCancelsOpeningOnJava() throws Exception {
        checkLeavingNpc("Java");
    }

    @Test public void leavingTheShopNpcWhileLoadingCancelsOpeningOnBedrock() throws Exception {
        checkLeavingNpc(".Bedrock");
    }

    private void checkLeavingNpc(String name) throws Exception {
        setup(name);
        var start = player.getPosition();
        var npc = new net.minestom.server.entity.Entity(net.minestom.server.entity.EntityType.INTERACTION);
        npc.setInstance(instance, start.add(0, 0, 1)).get(5, TimeUnit.SECONDS);
        try {
            assertTrue(GameEvents.economyNpcInRange(player, npc));
            commands.openFromNpc(player, "first", () -> GameEvents.economyNpcInRange(player, npc));
            player.teleport(start.add(0, 0, -7)).get(5, TimeUnit.SECONDS);
            assertFalse(GameEvents.economyNpcInRange(player, npc));
            finishTick();
            assertNull("先の操作の応答で離れた店を開かない", player.getOpenInventory());

            player.teleport(start).get(5, TimeUnit.SECONDS);
            commands.openFromNpc(player, "first", () -> GameEvents.economyNpcInRange(player, npc));
            finishTick();
            var logical = (ActionMenu) BedrockInventoryBridge.page(player.getOpenInventory());
            assertNotNull(logical);
            assertEquals("一番目", PlainTextComponentSerializer.plainText().serialize(logical.getTitle()));
        } finally {
            npc.remove();
        }
    }

    private static MasterData shopMaster() {
        return new MasterData(path -> {
            if (path.equals("master-data/health")) return JsonParser.parseString("""
                    {"lastSeedRunId":"ff7a935d-4a34-4e99-8b5e-c57498cc13be","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z"}
                    """);
            if (path.equals("master-data/runtime-filebase")) {
                var index = JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}").getAsJsonObject();
                for (String id : List.of("first", "second")) {
                    var file = new JsonObject();
                    file.addProperty("path", "45.features.shop/v1." + id + ".yml");
                    file.addProperty("content", """
                            {"schemaVersion":1,"type":"SHOP","id":"%s","name":"%s","items":[]}
                            """.formatted(id, id.equals("first") ? "一番目" : "二番目"));
                    index.getAsJsonArray("files").add(file);
                }
                var audioShop = new JsonObject();
                audioShop.addProperty("path", "45.features.shop/v1.audio_sample.yml");
                audioShop.addProperty("content", """
                        {"schemaVersion":1,"type":"SHOP","id":"audio_sample","name":"操作音確認","items":[
                          {"id":"first","itemId":"fixture-ore","category":"material","amount":1,"page":1,"slot":0,"priceGold":1000000},
                          {"id":"second","itemId":"fixture-ore","category":"material","amount":1,"page":2,"slot":0,"priceGold":1000000},
                          {"id":"free_sample","itemId":"fixture-ore","category":"material","amount":1,"page":2,"slot":1,"priceGold":0}
                        ]}
                        """);
                index.getAsJsonArray("files").add(audioShop);
                return index;
            }
            if (path.equals("Mob?category=NPC")) return new JsonArray();
            if (path.startsWith("Class/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":1,"items":[{
                      "master":{"schemaVersion":1,"id":"test","name":"fixture","baseStats":[],"growthPerLevel":[]}
                    }]}
                    """);
            if (path.startsWith("Item/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":1,"items":[{"master":{
                     "schemaVersion":1,"id":"fixture-ore","name":"テスト鉱石","category":"material","maxStack":64
                    }}]}
                    """);
            if (path.startsWith("Skill/details?")) {
                return JsonParser.parseString("{\"generation\":\"fixture\",\"total\":0,\"items\":[]}");
            }
            throw new AssertionError(path);
        });
    }

    private void finishTick() throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }
}
