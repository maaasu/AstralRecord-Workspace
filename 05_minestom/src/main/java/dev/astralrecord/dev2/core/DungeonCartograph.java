package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

import java.io.IOException;
import java.util.*;

/** 手に持つ装備個体を、現在選択中のキャラクター・挑戦の地図に登録する。 */
final class DungeonCartograph {
    static final int REGISTRATION_COST = 75;
    private final InventoryActions inventory;
    private final PlayerSessions sessions;
    private final MasterData masters;
    private final ChallengeRuns runs;
    private final Set<Binding> registered = java.util.concurrent.ConcurrentHashMap.newKeySet();

    record Binding(UUID run, UUID player, UUID account, UUID equipment) {}

    private record Held(UUID account, String item, UUID equipment, int slot) {}

    DungeonCartograph(
            InventoryActions inventory,
            PlayerSessions sessions,
            MasterData masters,
            ChallengeRuns runs) {
        this.inventory = inventory;
        this.sessions = sessions;
        this.masters = masters;
        this.runs = runs;
    }

    boolean rightClick(Player player) {
        Held held = held(player);
        if (held == null) return false;
        Run run = runs.find(player).orElse(null);
        if (runs.dungeonMap(player, run) == null) {
            player.sendMessage(Component.text("この地図は参加中のダンジョンで開けます。"));
            return true;
        }
        inventory.readLocal(
                player,
                view -> {
                    if (!held.equals(held(player))
                            || !held.account().equals(view.accountId())
                            || runs.dungeonMap(player, run) == null) return;
                    try {
                        register(player, run, held, view);
                        map(player, run, held, 0);
                    } catch (IOException failed) {
                        player.sendMessage(Component.text(failed.getMessage()));
                    }
                },
                failure -> player.sendMessage(Component.text("カルトグラフの所持情報を読み取れません。")));
        return true;
    }

    private Held held(Player player) {
        var session = sessions.get(player);
        if (session == null
                || session.joining
                || session.reloading
                || session.transferring
                || session.character == null
                || !session.character.gameplay()) return null;
        var character = session.character;
        int slot = player.getHeldSlot() + 1;
        var item = character.hotbar().get(slot);
        if (item == null || !item.matches(player.getItemInMainHand())) return null;
        var snapshot =
                session.inventoryDefinitions == null
                        ? masters.snapshot()
                        : session.inventoryDefinitions;
        if (!isCartograph(snapshot.item(item.id()))) return null;
        return new Held(character.accountId(), item.id(), item.instanceId(), slot);
    }

    static boolean isCartograph(JsonObject master) {
        if (master == null || !master.has("equipment") || !master.get("equipment").isJsonObject())
            return false;
        JsonObject gear = master.getAsJsonObject("equipment");
        return gear.has("slot")
                && gear.has("tag")
                && !gear.get("tag").isJsonNull()
                && "TOOL".equalsIgnoreCase(gear.get("slot").getAsString())
                && "CARTOGRAPH".equalsIgnoreCase(gear.get("tag").getAsString());
    }

    private synchronized void register(Player player, Run run, Held held, InventoryStore.View view)
            throws IOException {
        Binding binding = new Binding(run.id(), player.getUuid(), held.account(), held.equipment());
        JsonObject gear = equipment(held, view);
        if (!gear.has("durabilityValue") || gear.get("durabilityValue").getAsInt() <= 0)
            throw new IOException("カルトグラフの耐久が尽きています。");
        if (registered.contains(binding)) return;
        inventory.mutateLocal(
                player,
                view,
                current -> {
                    if (!held.equals(held(player)) || runs.dungeonMap(player, run) == null)
                        throw new IOException("手に持っている装備、または参加中の挑戦が変わりました。");
                    JsonObject instance = equipment(held, current);
                    instance.addProperty(
                            "durabilityValue",
                            remainingAfterRegistration(instance.get("durabilityValue").getAsInt()));
                    return current.withEquipment(held.equipment(), instance);
                });
        registered.add(binding);
        player.sendMessage(Component.text("地図を登録しました。カルトグラフの耐久を75消費しました。"));
    }

    static int remainingAfterRegistration(int durability) throws IOException {
        if (durability < REGISTRATION_COST) throw new IOException("地図の初回登録には耐久が75必要です。");
        return durability - REGISTRATION_COST;
    }

    private static JsonObject equipment(Held held, InventoryStore.View view) throws IOException {
        var entry = view.entryAt(new InventoryStore.Slot("HOTBAR", held.slot()));
        var gear = view.equipmentInstance(held.equipment());
        if (!held.account().equals(view.accountId())
                || entry == null
                || !"EQUIPMENT".equals(entry.instanceType())
                || !held.equipment().equals(entry.instanceId())
                || !held.item().equals(entry.itemId())
                || gear == null) throw new IOException("手に持っているカルトグラフを確認できません。");
        return gear;
    }

    private void map(Player player, Run run, Held held, int page) {
        var snapshot = runs.dungeonMap(player, run);
        if (snapshot == null || !held.equals(held(player))) return;
        var menu =
                new ActionMenu(
                        InventoryType.CHEST_6_ROW,
                        Component.text("ダンジョン地図　" + run.definition().name()));
        var rooms = snapshot.rooms();
        int columns = (int) Math.ceil(Math.sqrt(rooms.size()));
        int rowsPerPage = 5;
        int startRow = page * rowsPerPage;
        for (var room : rooms) {
            int row = room.id() / columns;
            if (row < startRow || row >= startRow + rowsPerPage) continue;
            int col = row % 2 == 0 ? room.id() % columns : columns - 1 - room.id() % columns;
            String status =
                    room.cleared()
                            ? "攻略済み"
                            : room.active() ? "戦闘中" : room.available() ? "進入可能" : "未開放";
            Material color =
                    room.cleared()
                            ? Material.GREEN_STAINED_GLASS_PANE
                            : room.active()
                                    ? Material.RED_STAINED_GLASS_PANE
                                    : room.available()
                                            ? Material.YELLOW_STAINED_GLASS_PANE
                                            : Material.GRAY_STAINED_GLASS_PANE;
            boolean here = room.id() == snapshot.currentRoom();
            String label =
                    (room.id() == 0 ? "入口" : room.boss() ? "ボス部屋" : "部屋 " + room.id())
                            + "　"
                            + status
                            + (here ? "　現在地" : "");
            menu.setItemStack(
                    (row - startRow) * 9 + col, icon(here ? Material.COMPASS : color, label));
        }
        if (page > 0)
            menu.button(45, icon(Material.ARROW, "前へ"), () -> map(player, run, held, page - 1));
        if ((startRow + rowsPerPage) * columns < rooms.size())
            menu.button(53, icon(Material.ARROW, "次へ"), () -> map(player, run, held, page + 1));
        var target = rooms.stream().filter(ChallengeRuns.MapRoom::available).findFirst();
        if (target.isPresent() && snapshot.cooldown() == 0) {
            int room = target.get().id();
            menu.button(
                    49,
                    icon(Material.ENDER_PEARL, "部屋 " + room + " へ緊急移動"),
                    () -> {
                        if (!held.equals(held(player))) return;
                        runs.emergency(player, run, room)
                                .thenAccept(
                                        success -> {
                                            if (!success) {
                                                player.sendMessage(
                                                        Component.text("現在はこの部屋へ緊急移動できません。"));
                                                return;
                                            }
                                            player.closeInventory();
                                            for (var member : run.members())
                                                if (member != player)
                                                    member.sendMessage(
                                                            Component.text(
                                                                            player.getUsername()
                                                                                    + " が部屋 "
                                                                                    + room
                                                                                    + " へ緊急移動しました。［合流する］",
                                                                            NamedTextColor.AQUA)
                                                                    .clickEvent(
                                                                            ClickEvent.runCommand(
                                                                                    "/dungeon"
                                                                                        + " emergency"
                                                                                        + " join "
                                                                                            + run
                                                                                                    .id()
                                                                                            + " "
                                                                                            + room)));
                                        });
                    });
        } else
            menu.setItemStack(
                    49,
                    icon(
                            Material.CLOCK,
                            snapshot.cooldown() > 0
                                    ? "緊急移動まで " + snapshot.cooldown() + " 秒"
                                    : "緊急移動先がありません"));
        menu.button(50, icon(Material.MAP, "地図を更新"), () -> map(player, run, held, page));
        BedrockInventoryBridge.open(player, menu);
    }

    private static ItemStack icon(Material material, String title) {
        return ItemStack.of(material).withCustomName(Component.text(title));
    }

    void closed(Run run) {
        registered.removeIf(binding -> binding.run().equals(run.id()));
    }
}
