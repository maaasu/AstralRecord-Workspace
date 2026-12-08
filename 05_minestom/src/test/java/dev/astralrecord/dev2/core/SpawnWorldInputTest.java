package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.nio.file.Files;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.world.DimensionType;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerInputEvent;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class SpawnWorldInputTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void spawnPressOpensTheSelectionOnlyForTheReadyPlayerInsideTheBaseRadius() throws Exception {
        verifySpawnMenu(true, TravelInterruption.NONE);
    }

    @Test public void noDestinationsExplainsWhyInsteadOfOpeningAnEmptyMenu() throws Exception {
        verifySpawnMenu(false, TravelInterruption.NONE);
    }

    @Test public void aCharacterReloadDuringSpawnTravelCannotMoveTheReplacementCharacter() throws Exception {
        verifySpawnMenu(true, TravelInterruption.CHARACTER_RELOAD);
    }

    @Test public void refusedWorldTravelUsesStandardRetryMessageAndAllowsAnotherAttempt() throws Exception {
        verifySpawnMenu(true, TravelInterruption.DESTINATION_DENIED);
    }

    @Test public void worldCommandChecksTheCharacterAgainBeforeMoving() throws Exception {
        verifySpawnMenu(true, TravelInterruption.COMMAND_CHARACTER_RELOAD);
    }

    @Test public void tradeFollowsMasterBaseTypeAndStillRejectsFields() throws Exception {
        verifySpawnMenu(true, TravelInterruption.TRADE_ZONES);
    }

    private enum TravelInterruption { NONE, CHARACTER_RELOAD, DESTINATION_DENIED, COMMAND_CHARACTER_RELOAD, TRADE_ZONES }

    private void verifySpawnMenu(boolean includeDestination, TravelInterruption interruption) throws Exception {
        MinecraftServer.init();
        var root = directory.getRoot().toPath();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(root);
        var worldRoot = Files.createDirectories(root.resolve("worlds"));
        var spawns = new JsonArray();
        var definitions = new JsonArray();
        var manager = MinecraftServer.getInstanceManager();
        var ids = new java.util.ArrayList<>(Worlds.availableWorlds(worldRoot));
        if (includeDestination) ids.add("arneria_island");
        if (interruption == TravelInterruption.TRADE_ZONES) ids.add("server_record");
        for (String id : ids) {
            var folder = Files.createDirectories(worldRoot.resolve(id));
            var original = manager.createInstanceContainer(new AnvilLoader(folder, DimensionType.OVERWORLD.key()));
            try {
                original.setTag(net.minestom.server.tag.Tag.String("fixture"), id);
                original.loadChunk(0, 0).join();
                original.setBlock(1, 63, 1, Block.STONE);
                original.saveChunksToStorage().join();
                original.saveInstance().join();
            } finally {
                manager.unregisterInstance(original);
            }
            var spawn = new JsonObject();
            spawn.addProperty("id", id);
            spawn.addProperty("x", 1.5);
            spawn.addProperty("y", 64);
            spawn.addProperty("z", 1.5);
            spawn.addProperty("yaw", 0);
            spawn.addProperty("pitch", 0);
            spawns.add(spawn);
            var definition = new JsonObject();
            definition.addProperty("id", id);
            definition.addProperty("baseWorldPath", id);
            boolean field = id.equals("arneria_island");
            boolean base = id.equals(Worlds.FIRST_WORLD) || id.equals("server_record");
            definition.addProperty("worldType", base ? "BASE" : field ? "OVERWORLD" : "HUB");
            definition.addProperty("displayName", field ? "アルネリア" : id);
            if (field) {
                var icon = new JsonObject();
                icon.addProperty("slot", 0);
                definition.add("overworldTeleportGui", icon);
                definition.add("adventureGuide", com.google.gson.JsonParser.parseString("""
                        {"recommendedLevelMin":1,"recommendedLevelMax":15,
                         "recommendedPartySizeMin":1,"recommendedPartySizeMax":6,
                         "notes":["海岸線を起点に島を巡る"]}
                        """));
            }
            definitions.add(definition);
        }
        var bootstrap = new JsonObject();
        if (includeDestination) {
            var unavailable = new JsonObject();
            unavailable.addProperty("id", "eriva_supercontinent");
            unavailable.addProperty("baseWorldPath", "eriva_supercontinent");
            unavailable.addProperty("worldType", "OVERWORLD");
            unavailable.addProperty("displayName", "エリヴァ");
            var slot = new JsonObject();
            slot.addProperty("slot", 1);
            unavailable.add("overworldTeleportGui", slot);
            definitions.add(unavailable);
        }
        bootstrap.add("worlds", spawns);
        bootstrap.add("npcs", new JsonArray());
        var worlds = new Worlds(worldRoot, bootstrap, definitions);
        if (interruption == TravelInterruption.TRADE_ZONES) {
            try {
                assertTrue(TradeCommands.allowedWorld(worlds, worlds.instance(Worlds.FIRST_WORLD)));
                assertTrue(TradeCommands.allowedWorld(worlds, worlds.instance("server_record")));
                assertTrue(TradeCommands.allowedWorld(worlds, worlds.instance("skill_tree")));
                assertFalse(TradeCommands.allowedWorld(worlds, worlds.instance("skyhaven_isle")));
                assertFalse(TradeCommands.allowedWorld(worlds, worlds.instance("arneria_island")));
                assertFalse(TradeCommands.allowedWorld(worlds, null));
            } finally {
                for (String id : worlds.names()) manager.unregisterInstance(worlds.instance(id));
            }
            return;
        }
        var sessions = new PlayerSessions();
        var notices = new java.util.ArrayList<net.kyori.adventure.text.Component>();
        var audio = new java.util.ArrayList<net.minestom.server.network.packet.server.play.SoundEffectPacket>();
        var player = player("SpawnRoute", fixture.playerId(), notices, audio);
        try {
            api.startCharacterRuntime();
            var home = worlds.instance(Worlds.FIRST_WORLD);
            var spawn = worlds.spawn(Worlds.FIRST_WORLD);
            var session = sessions.begin(player);
            session.character = api.loadCharacter(player.getUuid(), StorageTransportFixture.masterData().refresh()).state();
            player.setInstance(home, spawn.add(3, 0, 0)).join();
            new SpawnWorldMenus(worlds, sessions, api.messages()).register();

            key(player, false, false, false, true);
            assertNull(player.getOpenInventory());

            player.teleport(spawn).join();
            session.joining = false;
            if (interruption == TravelInterruption.COMMAND_CHARACTER_RELOAD) {
                GameCommands.astral(sessions, null, null, worlds, api, ignored -> "");
                var commands = MinecraftServer.getCommandManager();
                var first = new java.util.concurrent.atomic.AtomicBoolean(true);
                worlds.setTravelGuard((who, destination) -> {
                    if (first.compareAndSet(true, false)) session.characterGeneration++;
                    return true;
                });
                try {
                    commands.execute(player, "astral world arneria_island");
                    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
                    while (System.nanoTime() < deadline && player.getInstance() == home) {
                        MinecraftServer.getSchedulerManager().processTick();
                        Thread.sleep(10);
                    }
                    assertFalse("コマンドで移動を要求したことを確認", first.get());
                    assertSame("再読込前のコマンドで移動しない", home, player.getInstance());
                    worlds.setTravelGuard((who, destination) -> true);
                    commands.execute(player, "astral world arneria_island");
                    var field = worlds.instance("arneria_island");
                    deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                    while (System.nanoTime() < deadline && player.getInstance() != field) {
                        MinecraftServer.getSchedulerManager().processTick();
                        Thread.sleep(10);
                    }
                    assertSame("再読込後の普通のコマンドは移動できる", field, player.getInstance());
                } finally {
                    commands.unregister(commands.getCommand("astral"));
                }
                return;
            }
            key(player, false, false, false, true);
            var menu = BedrockInventoryBridge.page(player.getOpenInventory());
            if (!includeDestination) {
                assertNull(menu);
                assertTrue(notices.stream().map(PlainTextComponentSerializer.plainText()::serialize)
                        .anyMatch(line -> line.equals("[AstralRecord] 移動先リストに置くオーバーワールドが見つかりませんでした。")));
                return;
            }
            assertTrue(menu instanceof dev.astralrecord.dev2.shared.gui.ActionMenu);
            assertEquals("オーバーワールド転送", PlainTextComponentSerializer.plainText().serialize(((dev.astralrecord.dev2.shared.gui.ActionMenu) menu).getTitle()));
            assertFalse(menu.getItemStack(0).isAir());
            var lore = menu.getItemStack(0).get(net.minestom.server.component.DataComponents.LORE).stream()
                    .map(PlainTextComponentSerializer.plainText()::serialize).toList();
            assertEquals(java.util.List.of("推奨レベル: Lv.1-15", "推奨人数: 1-6人", "・海岸線を起点に島を巡る",
                    "クリックで移動"), lore);

            player.closeInventory();
            key(player, false, true, true, true);
            assertNull(player.getOpenInventory());
            key(player, true, true, true, false);
            player.teleport(spawn.add(3, 0, 0)).join();
            key(player, true, false, true, true);
            assertNull(player.getOpenInventory());
            key(player, true, true, true, false);
            player.teleport(spawn).join();
            key(player, true, false, true, true);
            assertNotNull(player.getOpenInventory());
            assertSame(home, player.getInstance());
            var displayed = player.getOpenInventory();
            audio.clear();
            dev.astralrecord.dev2.shared.gui.ActionMenu.click(new net.minestom.server.event.inventory.InventoryPreClickEvent(
                    displayed, player, new net.minestom.server.inventory.click.Click.Left(1)));
            assertSame(displayed, player.getOpenInventory());
            assertEquals(java.util.List.of("minecraft:block.note_block.bass"),
                    audio.stream().map(packet -> packet.soundEvent().key().asString()).toList());

            if (interruption == TravelInterruption.CHARACTER_RELOAD) {
                var first = new java.util.concurrent.atomic.AtomicBoolean(true);
                worlds.setTravelGuard((who, destination) -> {
                    if (first.compareAndSet(true, false)) session.characterGeneration++;
                    return true;
                });
                notices.clear();
            }
            if (interruption == TravelInterruption.DESTINATION_DENIED) {
                worlds.setTravelGuard((who, destination) -> false);
                notices.clear();
            }
            audio.clear();
            dev.astralrecord.dev2.shared.gui.ActionMenu.click(new net.minestom.server.event.inventory.InventoryPreClickEvent(
                    displayed, player, new net.minestom.server.inventory.click.Click.Left(0)));
            assertNull(player.getOpenInventory());
            assertEquals(java.util.List.of("minecraft:ui.button.click"),
                    audio.stream().map(packet -> packet.soundEvent().key().asString()).toList());

            var field = worlds.instance("arneria_island");
            if (interruption == TravelInterruption.CHARACTER_RELOAD) {
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                while (System.nanoTime() < deadline && player.getInstance() == home) {
                    MinecraftServer.getSchedulerManager().processTick();
                    Thread.sleep(10);
                }
                assertSame("古い操作で新しいキャラクターを転送しない", home, player.getInstance());
                return;
            }
            if (interruption == TravelInterruption.DESTINATION_DENIED) {
                MinecraftServer.getSchedulerManager().processTick();
                var text = notices.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
                assertTrue(text.toString(), text.contains("[AstralRecord] 移動できませんでした。時間をおいてもう一度お試しください。"));
                assertSame(home, player.getInstance());
                worlds.setTravelGuard((who, destination) -> true);
                key(player, true, true, true, false);
                key(player, true, false, true, true);
                assertNotNull(player.getOpenInventory());
                dev.astralrecord.dev2.shared.gui.ActionMenu.click(
                        new net.minestom.server.event.inventory.InventoryPreClickEvent(
                                player.getOpenInventory(), player, new net.minestom.server.inventory.click.Click.Left(0)));
            }
            awaitWorld(player, field, worlds.spawn("arneria_island"));
            key(player, true, true, true, false);
            key(player, true, false, true, true);
            awaitWorld(player, home, spawn);
            assertNull(player.getOpenInventory());
        } finally {
            player.remove();
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            for (String id : worlds.names()) manager.unregisterInstance(worlds.instance(id));
        }
    }

    private static void awaitWorld(Player player, net.minestom.server.instance.Instance destination,
                                   net.minestom.server.coordinate.Pos spawn) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            MinecraftServer.getSchedulerManager().processTick();
            if (player.getInstance() == destination && spawn.equals(player.getRespawnPoint())) {
                MinecraftServer.getSchedulerManager().processTick();
                assertTrue(spawn.samePoint(player.getPosition()));
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("転送先に到着しない: " + destination.getUuid());
    }

    private static void key(Player player, boolean oldForward, boolean oldShift, boolean forward, boolean shift) {
        player.inputs().refresh(forward, false, false, false, false, shift, false);
        EventDispatcher.call(input(player, oldForward, oldShift));
    }

    @Test public void worldMenuInputOnlyTriggersOnTheActualShiftPressEdge() {
        MinecraftServer.init();
        Player player = player("SpawnInputA");
        player.inputs().refresh(false, false, false, false, false, true, false);
        assertTrue(input(player, false, false).hasPressedShiftKey());

        player.inputs().refresh(true, false, false, false, false, true, false);
        assertFalse(input(player, false, true).hasPressedShiftKey());

        player.inputs().refresh(true, false, false, false, false, false, false);
        assertFalse(input(player, true, true).hasPressedShiftKey());

        player.inputs().refresh(true, false, false, false, false, true, false);
        assertTrue(input(player, true, false).hasPressedShiftKey());
    }

    @Test public void worldEntryExplainsMissingWaystoneAndUnloadedWorldSeparately() throws Exception {
        var messages = dev.astralrecord.dev2.shared.text.MessageCatalog.load(java.nio.file.Path.of(""), "");
        var destination = new dev.astralrecord.dev2.feature.world.SpawnWorldNavigation.Destination(
                "eriva_supercontinent", 40, "エリヴァ", "FILLED_MAP", "広大な探索域", "99a00015", false, null);
        var key = net.kyori.adventure.text.Component.text("エリヴァの道標");
        var plain = PlainTextComponentSerializer.plainText();
        var missing = SpawnWorldMenus.destinationLore(messages, "ja", destination, true, 0, key)
                .stream().map(plain::serialize).toList();
        assertEquals(java.util.List.of("広大な探索域", "", "必要: エリヴァの道標 ×1 （所持: 0）",
                "所持のみで移動できます。消費しません。", "必要なアイテムを所持していません。"), missing);
        assertEquals("このワールドは現在読み込まれていません。",
                plain.serialize(SpawnWorldMenus.destinationLore(messages, "ja", destination, false, 1, key).getLast()));
        assertEquals("クリックで移動",
                plain.serialize(SpawnWorldMenus.destinationLore(messages, "ja", destination, true, 1, key).getLast()));
    }

    private static PlayerInputEvent input(Player player, boolean previousForward, boolean previousShift) {
        return new PlayerInputEvent(player, previousForward, false, false, false, false, previousShift, false);
    }

    private static Player player(String name) {
        return player(name, UUID.randomUUID(), new java.util.ArrayList<>(), new java.util.ArrayList<>());
    }

    private static Player player(String name, UUID id, java.util.List<net.kyori.adventure.text.Component> notices,
                                 java.util.List<net.minestom.server.network.packet.server.play.SoundEffectPacket> audio) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket sound) audio.add(sound);
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(id, name)) {
            @Override public void sendMessage(net.kyori.adventure.text.Component message) { notices.add(message); }
        };
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        return player;
    }
}
