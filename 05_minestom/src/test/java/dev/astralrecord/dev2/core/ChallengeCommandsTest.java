package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.core.ChallengeCommands.Active;
import dev.astralrecord.dev2.core.ChallengeCommands.Entry;
import dev.astralrecord.dev2.core.ChallengeCommands.Kind;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class ChallengeCommandsTest {
    @Test
    public void commandManagerParsesAllRoutesAndChecksPermissionsBeforeCallingActions() {
        MinecraftServer.init();
        var actions = new RecordingActions();
        ChallengeCommands.register(actions);
        var manager = MinecraftServer.getCommandManager();
        var player = new TestPlayer();
        String id = actions.id.toString();

        for (String input : List.of("boss HOROLOGIUM", "boss cancel", "dungeon start test",
                "dungeon leave", "dungeon emergency join " + id + " 4", "defense", "defense join",
                "defense leave", "drop")) manager.execute(player, input);
        assertEquals(List.of("horologium", "cancel", "start test", "leave floor", "emergency " + id + ":4",
                "status", "join defense", "leave defense", "drop"), actions.calls);

        actions.calls.clear();
        for (String input : List.of("drop extra", "boss horologium extra", "boss cancel extra",
                "dungeon start test extra", "dungeon leave extra", "dungeon emergency join bad 4",
                "dungeon emergency join " + id + " NaN", "defense join someone", "bosstp", "dungeontp", "instancetp",
                "boss stop forbidden", "boss teleport boss " + id, "boss list")) manager.execute(player, input);
        assertTrue(actions.calls.isEmpty());
        assertNull(player.getOpenInventory());
        assertTrue(player.messages.contains(Component.text("challenge_permission")));
        manager.executeServerCommand("drop");
        manager.executeServerCommand("defense join");
        manager.executeServerCommand("boss teleport boss " + id);
        assertTrue(actions.calls.isEmpty());

        manager.executeServerCommand("boss stop group");
        assertEquals(List.of("stop group"), actions.calls);
        actions.admin = true;
        manager.execute(player, "boss list");
        String teleport = "boss teleport dungeon " + id;
        assertTrue(player.messages.stream().anyMatch(message ->
                ClickEvent.runCommand("/" + teleport).equals(message.clickEvent())));
        manager.execute(player, teleport);

        manager.execute(player, "bosstp extra");
        assertNull(player.getOpenInventory());
        manager.execute(player, "bosstp");
        clickEntry(player);
        manager.execute(player, "dungeontp");
        clickEntry(player);
        manager.execute(player, "instancetp");
        clickEntry(player);
        assertEquals(List.of("stop group", "leader DUNGEON:" + id, "entry BOSS:boss", "entry DUNGEON:dungeon",
                "entry DUNGEON:dungeon"), actions.calls);
    }

    private static void clickEntry(TestPlayer player) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(0));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    private static final class TestPlayer extends Player {
        final List<Component> messages = new ArrayList<>();
        private Inventory open;

        TestPlayer() {
            super(new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {}
                @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            }, new GameProfile(UUID.randomUUID(), "fixture"));
        }

        @Override public void sendMessage(Component message) { messages.add(message); }
        @Override public AbstractInventory getOpenInventory() { return open; }
        @Override public boolean openInventory(Inventory inventory) { open = inventory; return true; }
    }

    private static final class RecordingActions implements ChallengeCommands.Actions {
        final UUID id = UUID.randomUUID();
        final List<String> calls = new ArrayList<>();
        boolean admin;

        @Override public boolean isAdmin(Player player) { return admin; }
        @Override public String message(CommandSender sender, String key, Object... args) { return key; }
        @Override public Integer horologiumRecommendedLevel() { return null; }
        @Override public void startHorologium(Player player) { calls.add("horologium"); }
        @Override public void cancelBoss(Player player) { calls.add("cancel"); }
        @Override public List<Active> activeChallenges() { return List.of(new Active(Kind.DUNGEON, id, "active")); }
        @Override public boolean stopBoss(String selector) { return calls.add("stop " + selector); }
        @Override public boolean teleportToLeader(Player player, Kind kind, UUID id) {
            return calls.add("leader " + kind + ":" + id);
        }
        @Override public void startDungeon(Player player, String id) { calls.add("start " + id); }
        @Override public void leaveDungeon(Player player) { calls.add("leave floor"); }
        @Override public boolean joinEmergency(Player player, UUID sessionId, int roomId) {
            return calls.add("emergency " + sessionId + ":" + roomId);
        }
        @Override public void joinDefense(Player player) { calls.add("join defense"); }
        @Override public void leaveDefense(Player player) { calls.add("leave defense"); }
        @Override public void showDefenseStatus(Player player) { calls.add("status"); }
        @Override public List<Entry> entries() {
            return List.of(new Entry(Kind.BOSS, "boss", "Boss", 2, List.of(), true),
                    new Entry(Kind.DUNGEON, "dungeon", "Dungeon", 1, List.of(), true));
        }
        @Override public void teleportToEntry(Player player, Kind kind, String id) { calls.add("entry " + kind + ":" + id); }
        @Override public boolean openDrop(Player player) { return calls.add("drop"); }
    }
}
