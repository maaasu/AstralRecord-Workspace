package dev.astralrecord.dev2.feature.party;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerAnvilInputEvent;
import net.minestom.server.event.player.PlayerChatEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientCloseWindowPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.CloseWindowPacket;
import net.minestom.server.network.packet.server.play.OpenWindowPacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class PartyRecruitmentGuiTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void partyChatUsesTheCurrentCharacterLabelInsteadOfTheMinecraftLogin() throws Exception {
        MinecraftServer.init();
        var api = new StorageTransportFixture().connect(folder.newFolder().toPath());
        var feature = new PartyFeature(api, player -> "ja", player -> true, player -> false);
        var sender = player("MinecraftLogin");
        var recipient = player(".BedrockViewer");
        var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();

        feature.chatProfiles(p -> new PartyFeature.ChatProfile("星の旅人", 2,
                Component.text("剣士"), 14, true, true, false));
        assertEquals("[パーティー] [Dev2] [剣士 Lv.max] [AFK] 星の旅人#2: 集合 &a",
                plain.serialize(feature.chatLine(sender, recipient, "集合 &a")));

        feature.chatProfiles(p -> new PartyFeature.ChatProfile("管理用", 1,
                Component.text("管理"), 1, false, true, true));
        assertEquals("[パーティー] [Dev2] 管理用#1: 確認",
                plain.serialize(feature.chatLine(sender, recipient, "確認")));

        feature.chatProfiles(p -> null);
        assertEquals("[パーティー] MinecraftLogin: 確認",
                plain.serialize(feature.chatLine(sender, recipient, "確認")));
    }

    @Test public void globalChatKeepsTheExistingAudienceAndUsesTheCharacterLabel() throws Exception {
        MinecraftServer.init();
        var api = new StorageTransportFixture().connect(folder.newFolder().toPath());
        var feature = new PartyFeature(api, player -> "ja", player -> true, player -> false);
        var sender = player("MinecraftLogin");
        var audience = List.of(sender, player(".BedrockViewer"));
        var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        feature.chatProfiles(p -> new PartyFeature.ChatProfile("星の旅人", 2,
                Component.text("剣士"), 14, false, false, false));

        var event = new PlayerChatEvent(sender, audience, "  集合\t&a  ");
        feature.chat(event);
        assertFalse(event.isCancelled());
        assertEquals(audience, event.getRecipients());
        assertEquals("[全体] [Dev2] [剣士 Lv.14] 星の旅人#2: 集合 &a", plain.serialize(event.getFormattedMessage()));

        var cancelled = new PlayerChatEvent(sender, audience, "出さない");
        cancelled.setFormattedMessage(Component.text("existing"));
        cancelled.setCancelled(true);
        feature.chat(cancelled);
        assertEquals(Component.text("existing"), cancelled.getFormattedMessage());
        var blank = new PlayerChatEvent(sender, audience, "   ");
        feature.chat(blank);
        assertTrue(blank.isCancelled());
    }

    @Test public void acceptedPublicRelaySuppressesLocalEchoAndSendsLiteralBodyOnce() throws Exception {
        MinecraftServer.init();
        var sender = player("PublicSource");
        var audience = List.of(sender, player("PublicViewer"));
        var relayed = new ArrayList<String>();
        var feature = withPublicRelay(audience, (player, body) -> {
            assertSame(sender, player);
            relayed.add(body);
            return true;
        });
        var event = new PlayerChatEvent(sender, audience, "  集合\t&a  ");
        feature.chat(event);
        feature.chat(event);
        assertTrue(event.isCancelled());
        assertEquals(List.of("集合 &a"), relayed);
    }

    @Test public void declinedRelayKeepsLocalAudienceAndRestrictedEventsNeverRelay() throws Exception {
        MinecraftServer.init();
        var sender = player("DeclinedSource");
        var viewer = player("LocalViewer");
        var audience = List.of(sender, viewer);
        var relayed = new ArrayList<String>();
        var feature = withPublicRelay(audience, (player, body) -> {
            relayed.add(body);
            return false;
        });
        var declined = new PlayerChatEvent(sender, audience, "一度");
        feature.chat(declined);
        assertFalse(declined.isCancelled());
        assertEquals(audience, declined.getRecipients());
        assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(declined.getFormattedMessage()).contains("一度"));

        var restricted = new PlayerChatEvent(sender, List.of(sender), "限定");
        feature.chat(restricted);
        assertFalse(restricted.isCancelled());
        assertEquals(List.of(sender), restricted.getRecipients());
        var cancelled = new PlayerChatEvent(sender, audience, "中止");
        cancelled.setCancelled(true);
        feature.chat(cancelled);
        var blank = new PlayerChatEvent(sender, audience, " \t ");
        feature.chat(blank);
        assertTrue(blank.isCancelled());
        assertEquals(List.of("一度"), relayed);
    }

    @Test public void enabledPartyChatAndPartyCommandNeverEnterPublicRelay() throws Exception {
        MinecraftServer.init();
        var sender = player("PartySource");
        var audience = List.of(sender, player("Outsider"));
        var feature = withPublicRelay(audience, (player, body) -> {
            fail("Party-only text was offered to the public relay");
            return true;
        });
        var commands = MinecraftServer.getCommandManager();
        var command = feature.command();
        commands.register(command);
        try {
            commands.execute(sender, "party create");
            commands.execute(sender, "party chat 呼びかけ");
            commands.execute(sender, "party chat");
            var event = new PlayerChatEvent(sender, audience, "内緒");
            feature.chat(event);
            assertTrue(event.isCancelled());
        } finally {
            commands.unregister(command);
        }
    }

    private PartyFeature withPublicRelay(List<Player> audience, PartyFeature.PublicChatRelay relay) throws Exception {
        var api = new StorageTransportFixture().connect(folder.newFolder().toPath());
        return new PartyFeature(api, player -> "ja", player -> true, player -> false,
                player -> false, player -> null, relay, () -> audience);
    }

    @Test public void invalidDraftStaysOpenAndCorrectionReturnsToSettingsInBothEditions() throws Exception {
        MinecraftServer.init();
        var api = new StorageTransportFixture().connect(folder.newFolder().toPath());
        var feature = new PartyFeature(api, player -> "ja", player -> true, player -> false);
        for (String name : List.of("DraftJava", ".DraftBedrock")) {
            var player = player(name);
            var roster = new PartyRoster();
            roster.create(player.getUuid());
            roster.setRecruitmentMessage(player.getUuid(), "旧募集文");
            var menu = new PartyMenus(feature, roster);
            menu.openSettings(player, null);
            assertNotNull(player.getOpenInventory());
            click(player, 11);
            assertTrue(player.getOpenInventory() instanceof ActionMenu);
            var input = (ActionMenu) player.getOpenInventory();
            assertEquals(InventoryType.ANVIL, input.getInventoryType());

            menu.anvilInput(new PlayerAnvilInputEvent(player, input, "𠮷".repeat(51)));
            click(player, 0);
            assertSame(input, player.getOpenInventory());
            assertEquals("旧募集文", roster.party(player.getUuid()).recruitmentMessage());

            menu.anvilInput(new PlayerAnvilInputEvent(player, input, "期間限定ダンジョン"));
            click(player, 0);
            assertEquals("期間限定ダンジョン", roster.party(player.getUuid()).recruitmentMessage());
            var updated = BedrockInventoryBridge.page(player.getOpenInventory());
            assertTrue(updated instanceof ActionMenu);
            assertEquals(InventoryType.CHEST_3_ROW, ((ActionMenu) updated).getInventoryType());
        }
    }

    @Test public void bedrockReplacesAnvilAndChestInOrderAndIgnoresLateCloseForPriorWindow() throws Exception {
        MinecraftServer.init();
        var api = new StorageTransportFixture().connect(folder.newFolder().toPath());
        var feature = new PartyFeature(api, player -> "ja", player -> true, player -> false);
        var sent = new ArrayList<SendablePacket>();
        var player = player(".DraftPacket", sent);
        var roster = new PartyRoster();
        roster.create(player.getUuid());
        var menu = new PartyMenus(feature, roster);
        menu.openSettings(player, null);
        var settings = player.getOpenInventory();
        sent.clear();
        click(player, 11);
        var anvil = (ActionMenu) player.getOpenInventory();
        assertEquals(InventoryType.ANVIL, anvil.getInventoryType());
        assertEquals(Component.text("募集内容を入力", NamedTextColor.AQUA), anvil.getTitle());
        assertCloseThenOpen(sent, settings.getWindowId(), anvil.getWindowId());
        assertEquals(List.of("minecraft:block.chest.open"), soundKeys(sent));
        closeFromClient(player, settings.getWindowId());
        assertSame(anvil, player.getOpenInventory());

        sent.clear();
        menu.anvilInput(new PlayerAnvilInputEvent(player, anvil, ""));
        click(player, 0);
        assertSame(anvil, player.getOpenInventory());
        assertTrue(windows(sent).isEmpty());
        assertEquals(List.of("minecraft:block.note_block.bass"), soundKeys(sent));
        sent.clear();

        menu.anvilInput(new PlayerAnvilInputEvent(player, anvil, "採集同行"));
        click(player, 0);
        var destination = player.getOpenInventory();
        assertEquals(InventoryType.CHEST_6_ROW, ((ActionMenu) destination).getInventoryType());
        assertCloseThenOpen(sent, anvil.getWindowId(), destination.getWindowId());
        assertEquals(List.of("minecraft:entity.player.levelup"), soundKeys(sent));
        closeFromClient(player, anvil.getWindowId());
        assertSame(destination, player.getOpenInventory());
        closeFromClient(player, destination.getWindowId());
        assertNull(player.getOpenInventory());
    }

    @Test public void bedrockRecruitmentWithOccupiedCursorPreservesStackAcrossPhysicalWindows() throws Exception {
        MinecraftServer.init();
        var api = new StorageTransportFixture().connect(folder.newFolder().toPath());
        var feature = new PartyFeature(api, player -> "ja", player -> true, player -> false);
        var sent = new ArrayList<SendablePacket>();
        var player = player(".PartyCursor", sent);
        var roster = new PartyRoster();
        roster.create(player.getUuid());
        var menu = new PartyMenus(feature, roster);
        menu.openSettings(player, null);
        var settings = player.getOpenInventory();
        var cursor = ItemStack.of(Material.COBBLESTONE, 3).withCustomName(Component.text("fixture"));
        var below = ItemStack.of(Material.STICK, 2);
        player.getInventory().setCursorItem(cursor);
        player.getInventory().setItemStack(12, below);

        sent.clear();
        click(player, 11);
        var anvil = (ActionMenu) player.getOpenInventory();
        assertEquals(InventoryType.ANVIL, anvil.getInventoryType());
        assertCloseThenOpen(sent, settings.getWindowId(), anvil.getWindowId());
        closeFromClient(player, settings.getWindowId());
        assertSame(anvil, player.getOpenInventory());
        assertEquals(cursor, player.getInventory().getCursorItem());

        sent.clear();
        menu.anvilInput(new PlayerAnvilInputEvent(player, anvil, "フィールド周回"));
        click(player, 0);
        var returned = player.getOpenInventory();
        assertEquals(InventoryType.CHEST_6_ROW, ((ActionMenu) returned).getInventoryType());
        assertCloseThenOpen(sent, anvil.getWindowId(), returned.getWindowId());
        closeFromClient(player, anvil.getWindowId());
        assertSame(returned, player.getOpenInventory());
        assertEquals(InventoryType.CHEST_3_ROW,
                BedrockInventoryBridge.logical((ActionMenu) returned).getInventoryType());
        assertEquals("フィールド周回", roster.party(player.getUuid()).recruitmentMessage());
        assertEquals(cursor, player.getInventory().getCursorItem());
        assertEquals(below, player.getInventory().getItemStack(12));
        for (int i = 0; i < player.getInventory().getSize(); i++) {
            assertNotEquals(Material.COBBLESTONE, player.getInventory().getItemStack(i).material());
        }
    }

    @Test public void recruitmentSettingsPlayOutcomeAndBackSoundsWithoutClosingBedrockChest() throws Exception {
        MinecraftServer.init();
        var api = new StorageTransportFixture().connect(folder.newFolder().toPath());
        var feature = new PartyFeature(api, player -> "ja", player -> true, player -> false);
        for (String name : List.of("SettingsJava", ".SettingsBedrock")) {
            var sent = new ArrayList<SendablePacket>();
            var player = player(name, sent);
            var bedrock = BedrockInventoryBridge.isBedrock(player);
            GuiSound.applied(player, true);
            var roster = new PartyRoster();
            roster.create(player.getUuid());
            var menu = new PartyMenus(feature, roster);
            menu.openSettings(player, null);
            var window = player.getOpenInventory();
            sent.clear();

            click(player, 15);
            assertFalse(roster.party(player.getUuid()).published());
            assertEquals(List.of(bedrock ? "minecraft:block.note_block.bass" : "astralrecord:gui.deny"), soundKeys(sent));
            sent.clear();

            var approval = roster.party(player.getUuid()).approvalRequired();
            click(player, 13);
            assertEquals(!approval, roster.party(player.getUuid()).approvalRequired());
            assertEquals(List.of(bedrock ? "minecraft:entity.player.levelup" : "astralrecord:gui.success"), soundKeys(sent));
            sent.clear();

            roster.setRecruitmentMessage(player.getUuid(), "ダンジョン同行");
            menu.openSettings(player, null);
            sent.clear();
            click(player, 15);
            assertTrue(roster.party(player.getUuid()).published());
            assertEquals(List.of(bedrock ? "minecraft:entity.player.levelup" : "astralrecord:gui.success"), soundKeys(sent));
            sent.clear();
            click(player, 21);
            assertEquals(List.of(bedrock ? "minecraft:ui.button.click" : "astralrecord:gui.select"), soundKeys(sent));
            if (bedrock) {
                assertSame(window, player.getOpenInventory());
                assertTrue(windows(sent).isEmpty());
            }
        }
    }

    private static void assertCloseThenOpen(List<SendablePacket> sent, int source, int target) {
        var sequence = windows(sent);
        assertEquals(2, sequence.size());
        assertEquals(source, ((CloseWindowPacket) sequence.get(0)).windowId());
        assertEquals(target, ((OpenWindowPacket) sequence.get(1)).windowId());
    }

    private static List<String> soundKeys(List<SendablePacket> sent) {
        return sent.stream().filter(SoundEffectPacket.class::isInstance).map(SoundEffectPacket.class::cast)
                .map(sound -> sound.soundEvent().key().asString()).toList();
    }

    private static List<SendablePacket> windows(List<SendablePacket> sent) {
        return sent.stream().filter(p -> p instanceof OpenWindowPacket || p instanceof CloseWindowPacket).toList();
    }

    private static void closeFromClient(Player player, int window) {
        player.addPacketToQueue(new ClientCloseWindowPacket(window));
        player.interpretPacketQueue();
    }

    private static void click(Player player, int slot) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    private static Player player(String name) {
        return player(name, new ArrayList<>());
    }

    private static Player player(String name, List<SendablePacket> packets) {
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        return new Player(wire, new GameProfile(UUID.randomUUID(), name));
    }
}
