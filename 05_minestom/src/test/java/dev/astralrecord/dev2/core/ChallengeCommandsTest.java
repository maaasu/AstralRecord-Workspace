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
import net.kyori.adventure.identity.Identity;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.condition.CommandCondition;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.TagHandler;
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
        actions.suggestAdmin = true; // 補完のキャッシュが残っていても実行を拒否する。
        for (String input : List.of("drop extra", "boss horologium extra", "boss cancel extra",
                "dungeon start test extra", "dungeon leave extra", "dungeon emergency join bad 4",
                "dungeon emergency join " + id + " NaN", "defense join someone", "bosstp", "dungeontp", "instancetp",
                "boss stop forbidden", "boss teleport boss " + id, "boss list")) manager.execute(player, input);
        assertTrue(actions.calls.isEmpty());
        assertEquals(0, actions.listRequests);
        assertNull(player.getOpenInventory());
        assertTrue(player.messages.contains(Component.text("challenge_permission")));
        manager.executeServerCommand("drop");
        manager.executeServerCommand("defense join");
        manager.executeServerCommand("boss teleport boss " + id);
        manager.execute(new UnknownSender(), "boss stop forbidden");
        manager.execute(new UnknownSender(), "boss list");
        assertTrue(actions.calls.isEmpty());
        assertEquals(0, actions.listRequests);

        manager.executeServerCommand("boss stop group");
        manager.execute(manager.getConsoleSender(), "boss stop console");
        assertEquals(List.of("stop group", "stop console"), actions.calls);
        actions.suggestAdmin = false; // 新たに付与された権限を入力時の照会で使う。
        actions.admin = true;
        manager.execute(player, "boss list");
        assertEquals(1, actions.listRequests);
        String teleport = "boss teleport dungeon " + id;
        assertTrue(player.messages.stream().anyMatch(message ->
                ClickEvent.runCommand("/" + teleport).equals(message.clickEvent())));
        manager.execute(player, teleport);

        manager.execute(player, "bosstp extra");
        assertNull(player.getOpenInventory());
        manager.execute(player, "bosstp");
        var menu = player.getOpenInventory();
        assertNotNull(menu);
        actions.admin = false;
        click(player, 0);
        click(player, 46);
        assertSame(menu, player.getOpenInventory());
        assertEquals(List.of("stop group", "stop console", "leader DUNGEON:" + id), actions.calls);
        actions.admin = true;
        click(player, 0);
        manager.execute(player, "dungeontp");
        click(player, 0);
        manager.execute(player, "instancetp");
        actions.deferAdmin = true;
        click(player, 0);
        player.closeInventory();
        actions.pending.run();
        actions.deferAdmin = false;
        manager.execute(player, "instancetp");
        click(player, 0);
        assertEquals(List.of("stop group", "stop console", "leader DUNGEON:" + id, "entry BOSS:boss",
                "entry DUNGEON:dungeon", "entry DUNGEON:dungeon"), actions.calls);
    }

    private static void click(TestPlayer player, int slot) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot));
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
        @Override public void closeInventory() { open = null; }
    }

    private static final class UnknownSender implements CommandSender {
        private final TagHandler tags = TagHandler.newHandler();

        @Override public TagHandler tagHandler() { return tags; }
        @Override public Identity identity() { return Identity.nil(); }
    }

    private static final class RecordingActions implements ChallengeCommands.Actions {
        final UUID id = UUID.randomUUID();
        final List<String> calls = new ArrayList<>();
        boolean admin;
        boolean suggestAdmin;
        int listRequests;
        boolean deferAdmin;
        Runnable pending;

        @Override public boolean maySuggestAdmin(Player player) { return suggestAdmin; }
        @Override public CommandCondition adminPlayerCondition() {
            return (sender, input) -> sender instanceof Player && (input != null || suggestAdmin);
        }
        @Override public void authorizeAdmin(Player player, Runnable action) {
            if (!admin) player.sendMessage(Component.text("challenge_permission"));
            else if (deferAdmin) pending = action;
            else action.run();
        }
        @Override public String message(CommandSender sender, String key, Object... args) { return key; }
        @Override public Integer horologiumRecommendedLevel() { return null; }
        @Override public void startHorologium(Player player) { calls.add("horologium"); }
        @Override public void cancelBoss(Player player) { calls.add("cancel"); }
        @Override public List<Active> activeChallenges() {
            listRequests++;
            return List.of(new Active(Kind.DUNGEON, id, "active"));
        }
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
