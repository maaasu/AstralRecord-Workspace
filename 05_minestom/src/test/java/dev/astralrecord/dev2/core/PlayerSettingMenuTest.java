package dev.astralrecord.dev2.core;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.*;
import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.feature.skill.input.ActionRing;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryCloseEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.potion.PotionEffect;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PlayerSettingMenuTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void draftsSaveOnPageExitAndLanguageRemainsLocal() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var root = directory.getRoot().toPath();
        var api = fixture.connect(root);
        java.nio.file.Files.copy(java.nio.file.Path.of("config/lang/user-management-ja.json"),
                root.resolve("config/lang/user-management-ja.json"));
        var sessions = new PlayerSessions();
        List<Component> chat = new ArrayList<>();
        List<String> sounds = new ArrayList<>();
        var connection = new PlayerConnection() {
            public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) sounds.add(sound.soundEvent().key().asString());
            }
            public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(fixture.playerId(), "SettingsTest")) {
            @Override public void sendMessage(Component message) { chat.add(message); }
        };
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        connection.setPlayer(player);
        player.setPendingOptions(world, false);
        player.setRespawnPoint(new net.minestom.server.coordinate.Pos(8, 65, 8));
        player.UNSAFE_init().join();
        var session = sessions.begin(player);
        try {
            api.startCharacterRuntime();
            session.character = api.loadCharacter(player.getUuid(), StorageTransportFixture.masterData().refresh()).state();
            session.leaseId = fixture.join(api);
            session.leaseAccount = fixture.accountId();
            session.settings = api.loadPlayerSettings(player.getUuid());
            session.joining = false;
            var menus = new PlayerMenus(api, sessions, null, null);
            menus.settings = new PlayerSettingActions(api, sessions, new UserAccess(root, api), sessions::adminCharacter);
            MinecraftServer.getGlobalEventHandler().addListener(InventoryCloseEvent.class, PlayerSettingMenu::closed);
            GameCommands.registerSettings(menus);
            menus.mainOpened(player);
            assertEquals(List.of("minecraft:block.chest.open"), sounds);
            sounds.clear();
            menus.navigateMenu(player, "settings");
            assertEquals(List.of("minecraft:block.chest.open"), sounds);
            PlayerSettingMenu.refresh(player);
            assertEquals(1, sounds.size());
            var menu = player.getOpenInventory();
            assertEquals(54, menu.getSize());
            assertEquals(Material.ORANGE_BANNER, menu.getItemStack(10).material());
            assertEquals(Material.SPYGLASS, menu.getItemStack(22).material());
            click(player, 22);
            assertEquals(List.of("minecraft:block.chest.open", "minecraft:block.lever.click"), sounds);
            assertEquals(Boolean.TRUE, menu.getItemStack(22).get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE));
            var lore = menu.getItemStack(22).get(DataComponents.LORE);
            assertEquals("保存済み: OFF → 変更予定: ON", plain(lore.getFirst()));
            assertEquals(0, fixture.postCount());
            click(player, 33);
            drain(sessions, session);
            assertEquals("ja", api.playerLanguage(player.getUuid()));
            assertEquals(0, fixture.postCount());
            sounds.clear();
            click(player, 51);
            assertEquals(List.of("minecraft:ui.button.click"), sounds);
            drain(sessions, session);
            assertEquals(1, fixture.commitCount());
            assertEquals(Material.MAP, player.getOpenInventory().getItemStack(12).material());
            assertTrue(player.hasEffect(PotionEffect.NIGHT_VISION));
            click(player, 12);
            PlayerSettingMenu.closed(new InventoryCloseEvent(player.getOpenInventory(), player, true));
            player.closeInventory();
            drain(sessions, session);
            assertEquals(2, fixture.commitCount());
            assertEquals("OFF", api.loadPlayerSettings(player.getUuid()).value(QUEST_HUD_DISPLAY));
            var commands = MinecraftServer.getCommandManager();
            commands.execute(player, "setting action-ring-hold-select on extra");
            drain(sessions, session);
            assertEquals("ON", api.loadPlayerSettings(player.getUuid()).value(ACTION_RING_HOLD_SELECT));
            commands.execute(player, "setting");
            assertTrue(chat.stream().map(PlayerSettingMenuTest::plain).anyMatch(s -> s.contains("現在の設定: アクションリング長押し選択 = ON")));
            commands.execute(player, "setting gui");
            assertEquals(Material.SPYGLASS, player.getOpenInventory().getItemStack(22).material());
            commands.execute(player, "setting language ja");
            drain(sessions, session);
            assertEquals("ja", api.playerLanguage(player.getUuid()));
            assertEquals(List.of("very_low", "very_high"), suggestions(player, "setting particle_density VeRy"));
            assertEquals(List.of("on", "off"), suggestions(player, "setting night_vision "));
            assertTrue(suggestions(player, "setting unknown ").isEmpty());
            assertTrue(menus.settings.canSuggest(player, ACTION_RING_HOLD_SELECT));
            assertFalse(menus.settings.canSuggest(player, SPAWNER_VISUAL_MODE));
            assertEquals(List.of("on", "off"), suggestions(player, "setting performance_info_display "));

            click(player, 22);
            commands.execute(player, "setting gui");
            assertEquals("OFF", session.settings.value(NIGHT_VISION));
            click(player, 22);
            PlayerSettingMenu.finish(player);
            drain(sessions, session);
            assertEquals("ON", api.loadPlayerSettings(player.getUuid()).value(NIGHT_VISION));

            var bedrock = new Player(new PlayerConnection() {
                public void sendPacket(SendablePacket packet) {}
                public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            }, new GameProfile(new java.util.UUID(0, 17), ".SettingsTest"));
            var bedrockSession = sessions.begin(bedrock);
            bedrockSession.joining = false;
            bedrockSession.character = session.character;
            bedrockSession.settings = session.settings;
            menus.showSettings(bedrock, false);
            assertTrue(bedrock.getOpenInventory().getItemStack(25).isAir());
            click(bedrock, 51);
            var unavailable = bedrock.getOpenInventory().getItemStack(13);
            assertEquals(net.kyori.adventure.text.format.NamedTextColor.RED,
                    unavailable.get(DataComponents.CUSTOM_NAME).color());
            click(bedrock, 13);
            assertEquals(unavailable, bedrock.getOpenInventory().getItemStack(13));
            assertFalse(menus.settings.canSuggest(bedrock, ACTION_RING_COOLDOWN_DISPLAY));
            assertTrue(menus.settings.canSuggest(bedrock, QUEST_HUD_DISPLAY));
            assertTrue(menus.settings.canSuggest(bedrock, COMBAT_DPS_DISPLAY));
            assertTrue(suggestions(bedrock, "setting mspt_display ").isEmpty());
            commands.execute(bedrock, "setting mspt_display on");
            assertEquals("OFF", bedrockSession.settings.value(MSPT_DISPLAY));
            var physical = bedrock.getOpenInventory();
            for (int slot : new int[]{13, 14, 21, 22, 23, 30, 31}) {
                var item = physical.getItemStack(slot);
                assertEquals(net.kyori.adventure.text.format.NamedTextColor.RED, item.get(DataComponents.CUSTOM_NAME).color());
                click(bedrock, slot);
                assertEquals(item, physical.getItemStack(slot));
            }
            var dps = physical.getItemStack(15);
            assertEquals(Material.CLOCK, dps.material());
            click(bedrock, 15);
            assertNotEquals(dps, physical.getItemStack(15));
            click(bedrock, 15);
            assertEquals(dps, physical.getItemStack(15));
            click(bedrock, 49);
            assertSame(physical, bedrock.getOpenInventory());
            assertSettingsReturnToOrigin(menus, bedrock);
            assertSettingsReturnToOrigin(menus, player);
            assertStaleSettingsCloseOnInput(menus, bedrock, bedrockSession);
            assertStaleSettingsCloseOnInput(menus, player, session);
            sessions.remove(bedrock);

            // 別のクライアントが既存行を更新し、未知キーも追加している。
            fixture.updateSettingOutsideSession("DROP_LOG_DISPLAY", "{\"enabled\":false}");
            fixture.updateSettingOutsideSession("PAPER_ONLY", "{\"future\":7}");
            player.closeInventory();
            commands.execute(player, "setting gui");
            assertEquals(Material.BARRIER, player.getOpenInventory().getItemStack(49).material());
            click(player, 25);
            click(player, 49);
            assertNull(player.getOpenInventory());
            assertFalse(dev.astralrecord.dev2.feature.playersetting.PlayerSettings.enabled(player, ACTION_RING_HOLD_SELECT));
            drain(sessions, session);
            var latest = api.loadPlayerSettings(player.getUuid());
            assertEquals("OFF", latest.value(ACTION_RING_HOLD_SELECT));
            assertEquals("OFF", latest.value(DROP_LOG_DISPLAY));
            var posts = fixture.postedSnapshotIds();
            assertNotEquals(posts.getLast(), posts.get(posts.size() - 2));
            assertTrue(fixture.lastPostedSnapshot().toString().contains("PAPER_ONLY"));

            fixture.snapshotsUnavailable(true);
            commands.execute(player, "setting gui");
            click(player, 25);
            click(player, 49);
            var weapon = net.minestom.server.item.ItemStack.of(Material.IRON_SWORD);
            var slot = new ActionRing.Slot("normal_attack", ActionRing.NORMAL_ATTACK, Component.text("攻撃"), Material.IRON_SWORD, true, 0);
            var slots = java.util.Collections.nCopies(ActionRing.SLOT_COUNT, slot);
            var ring = new ActionRing(p -> new ActionRing.Context(p, fixture.accountId(), weapon, slots, true), (p, id) -> true);
            var events = net.minestom.server.event.EventNode.all("settings-ring");
            ring.register(events);
            assertTrue(ring.use(player));
            events.call(new net.minestom.server.event.player.PlayerTickEvent(player));
            var projected = dev.astralrecord.dev2.feature.skill.input.HotbarProjection.project(player,
                    new net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket(player.getHeldSlot(), weapon));
            assertEquals(Material.TRIDENT, ((net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket) projected).itemStack().material());
            ring.forget(player);
            drain(sessions, session);
            commands.execute(player, "setting gui");
            click(player, 22);
            click(player, 49);
            assertFalse(player.hasEffect(PotionEffect.NIGHT_VISION));
            drain(sessions, session);
            assertTrue(session.settings.pending());
            fixture.snapshotsUnavailable(false);
            session.closeLease(api);
            session.flushSettings(api);
            assertFalse(session.settings.pending());
            latest = api.loadPlayerSettings(player.getUuid());
            assertEquals("ON", latest.value(ACTION_RING_HOLD_SELECT));
            assertEquals("OFF", latest.value(NIGHT_VISION));

            fixture.settingsUnavailable(true);
            session.settings = null;
            assertThrows(java.io.IOException.class, () -> api.loadPlayerSettings(player.getUuid()));
            commands.execute(player, "setting gui");
            click(player, 33);
            drain(sessions, session);
            assertEquals("ja", api.playerLanguage(player.getUuid()));
        } finally {
            sessions.shutdown(p -> sessions.finish(session, () -> session.closeLease(api)));
            api.stopCharacterRuntime();
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static List<String> suggestions(Player player, String input) {
        var command = MinecraftServer.getCommandManager().getCommand("setting");
        var argument = command.getSyntaxes().stream().flatMap(s -> java.util.Arrays.stream(s.getArguments()))
                .filter(a -> a.getId().equals("value")).findFirst().orElseThrow();
        var suggestion = new net.minestom.server.command.builder.suggestion.Suggestion(input, 0, 0);
        argument.getSuggestionCallback().apply(player, new net.minestom.server.command.builder.CommandContext(input), suggestion);
        return suggestion.getEntries().stream().map(net.minestom.server.command.builder.suggestion.SuggestionEntry::getEntry).toList();
    }

    private static void assertSettingsReturnToOrigin(PlayerMenus menus, Player player) {
        var previous = new ActionMenu(net.minestom.server.inventory.InventoryType.CHEST_6_ROW, Component.text("元の画面"));
        var physical = dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge.open(player, previous);
        assertNotNull(physical);
        menus.showSettings(player, false);
        click(player, 51);
        click(player, 49);
        assertTrue(PlayerSettingMenu.isOpen(player));
        menus.showSettings(player, false);
        click(player, 49);
        assertSame(previous, dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge.page(player.getOpenInventory()));
        if (dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge.isBedrock(player))
            assertSame(physical, player.getOpenInventory());
    }

    private static void assertStaleSettingsCloseOnInput(PlayerMenus menus, Player player,
                                                         PlayerSessions.Session session) {
        var previous = new ActionMenu(net.minestom.server.inventory.InventoryType.CHEST_6_ROW, Component.text("元の画面"));
        assertNotNull(dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge.open(player, previous));
        menus.showSettings(player, false);
        var account = session.character.accountId();
        PlayerSettingMenu.finish(player);
        session.characterGeneration++;
        assertEquals(account, session.character.accountId());
        click(player, 49);
        assertNull("再読込前のメニューは復元できない", player.getOpenInventory());

        assertNotNull(dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge.open(player, previous));
        menus.showSettings(player, false);
        var saved = session.settings.value(NIGHT_VISION);
        PlayerSettingMenu.finish(player);
        session.characterGeneration++;
        click(player, 22);
        assertNull(player.getOpenInventory());
        assertEquals(saved, session.settings.value(NIGHT_VISION));
    }

    private static String plain(Component value) { return PlainTextComponentSerializer.plainText().serialize(value); }
    private static void click(Player player, int slot) {
        ActionMenu.click(new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot)));
    }

    private static void drain(PlayerSessions sessions, PlayerSessions.Session session) throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }
}
