package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.DungeonMap;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.MapRoom;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.feature.challenge.DungeonMapRoomState;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;

import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;

/** 手に持つ装備個体を、現在選択中のキャラクター・挑戦の地図に登録する。 */
final class DungeonCartograph {
    static final int REGISTRATION_COST = 75;
    private static final Tag<MapView> MAP_VIEW = Tag.Transient("astralrecord.dungeon_map_view");
    private final InventoryActions inventory;
    private final PlayerSessions sessions;
    private final MasterData masters;
    private final ChallengeRuns runs;
    private final MessageCatalog messages;
    private final Set<Binding> registered = java.util.concurrent.ConcurrentHashMap.newKeySet();

    record Binding(UUID run, UUID player, UUID account, UUID equipment) {}

    private record Held(UUID account, String item, UUID equipment, int slot) {}

    private record MapView(Run run, int page, String language, BooleanSupplier hasCartograph) {}

    DungeonCartograph(
            InventoryActions inventory,
            PlayerSessions sessions,
            MasterData masters,
            ChallengeRuns runs, MessageCatalog messages) {
        this.messages = messages;
        this.inventory = inventory;
        this.sessions = sessions;
        this.masters = masters;
        this.runs = runs;
        runs.onDungeonMapChanged(this::refreshOpenMaps);
    }

    boolean rightClick(Player player) {
        Held held = held(player);
        if (held == null) return false;
        Run run = runs.find(player).orElse(null);
        if (runs.dungeonMap(player, run) == null) {
            tell(player, "P_7075");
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
                        var session = sessions.get(player);
                        if (session != null) {
                            openMap(player, run, 0, session.language, () -> held.equals(held(player)));
                        }
                    } catch (IOException failed) {
                        tell(player, failed instanceof RegistrationError known ? known.key : "P_7063");
                    }
                },
                failure -> tell(player, "P_7063"));
        return true;
    }

    void tickHeldDisplay(Player player) {
        if (player.getAliveTicks() % 5 != 0) return;
        if (player.isDead() || player.getOpenInventory() != null) {
            CartographHeldDisplay.clear(player, true);
            return;
        }
        var run = runs.find(player).orElse(null);
        if (run != null && run.instance() == player.getInstance()) {
            Held held = held(player);
            if (held != null && registered.contains(new Binding(run.id(), player.getUuid(), held.account(), held.equipment()))) {
                var session = sessions.get(player);
                var view = session == null ? null : session.inventory.view();
                var item = view == null ? null : view.equipmentInstance(held.equipment());
                if (item != null && item.has("durabilityValue") && item.get("durabilityValue").getAsInt() > 0) {
                    var layout = runs.heldMapLayout(player, run);
                    if (layout != null) {
                        CartographHeldDisplay.update(player, held.slot() - 1, held.equipment(), layout);
                        return;
                    }
                }
            }
        }
        CartographHeldDisplay.clear(player, true);
    }

    void disconnect(Player player) {
        CartographHeldDisplay.clear(player, false);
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
            throw new RegistrationError("P_7104");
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
        tell(player, "P_7064");
    }

    private void tell(Player player, String key) {
        var session = sessions.get(player);
        messages.sendSystem(player, session == null ? "ja" : session.language, key);
    }

    private static final class RegistrationError extends IOException {
        private final String key;

        private RegistrationError(String key) {
            super(key);
            this.key = key;
        }
    }

    static int remainingAfterRegistration(int durability) throws IOException {
        if (durability < REGISTRATION_COST) throw new RegistrationError("P_7062");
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

    void openMap(Player player, Run run, int page, String language, BooleanSupplier hasCartograph) {
        if (!hasCartograph.getAsBoolean()) return;
        var snapshot = runs.dungeonMap(player, run);
        if (snapshot == null) return;
        var view = new MapView(run, page, language, hasCartograph);
        var menu = renderMap(player, view, snapshot);
        if (run.state() != ChallengeRuns.State.RESULT) menu.setTag(MAP_VIEW, view);
        BedrockInventoryBridge.open(player, menu);
    }

    private void refreshOpenMaps(Run run) {
        for (var player : run.members()) {
            if (!player.isOnline()) continue;
            // 現在開いている論理ページを参照する。閉じた画面・別メニューは更新対象から自然に外れる。
            if (!(BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu menu)) continue;
            var view = menu.getTag(MAP_VIEW);
            if (view == null || view.run() != run) continue;
            var snapshot = runs.dungeonMap(player, run);
            if (run.state() == ChallengeRuns.State.RESULT) menu.removeTag(MAP_VIEW);
            if (snapshot != null && menu.refreshFrom(renderMap(player, view, snapshot))) {
                BedrockInventoryBridge.refresh(player, menu);
            }
        }
    }

    private ActionMenu renderMap(Player player, MapView view, DungeonMap snapshot) {
        Run run = view.run();
        int page = view.page();
        String language = view.language();
        var menu =
                new ActionMenu(
                        InventoryType.CHEST_6_ROW,
                        Component.text("ダンジョン地図　" + run.definition().name()));
        var rooms = snapshot.rooms();
        for (var corridor : snapshot.corridors()) {
            if (corridor.page() == page)
                menu.setItemStack(corridor.slot(), corridorIcon(corridor, messages.text(language, "dungeon_branch_corridor")));
        }
        boolean fighting = rooms.stream().anyMatch(room -> room.id() == snapshot.currentRoom()
                && room.state() == DungeonMapRoomState.ACTIVE);
        for (var room : rooms) {
            if (room.page() != page) continue;
            boolean here = room.id() == snapshot.currentRoom();
            if (!fighting && room.state() == DungeonMapRoomState.CLEARED) {
                menu.button(room.slot(), roomIcon(room, here, language, "dungeon_branch_travel"), () -> {
                    if (view.hasCartograph().getAsBoolean() && runs.teleportToClearedRoom(player, run, room.id()))
                        player.closeInventory();
                });
            } else if (room.emergencyTarget() && snapshot.cooldown() == 0) {
                menu.button(room.slot(), roomIcon(room, here, language, "dungeon_branch_emergency"), () -> {
                    if (view.hasCartograph().getAsBoolean()) emergency(player, run, room.id());
                });
            } else menu.setItemStack(room.slot(), ActionMenu.control(roomIcon(room, here, language, null)));
        }
        if (page > 0)
            menu.button(45, icon(Material.ARROW, "前へ"), () -> openMap(player, run, page - 1, language, view.hasCartograph()));
        if (rooms.stream().anyMatch(room -> room.page() > page))
            menu.button(53, icon(Material.ARROW, "次へ"), () -> openMap(player, run, page + 1, language, view.hasCartograph()));
        if (snapshot.cooldown() > 0)
            menu.setItemStack(49, icon(Material.CLOCK, "緊急移動まで " + snapshot.cooldown() + " 秒"));
        menu.button(50, icon(Material.MAP, "地図を更新"), () -> openMap(player, run, page, language, view.hasCartograph()));
        return menu;
    }

    private ItemStack roomIcon(MapRoom room, boolean here, String language, String action) {
        var section = messages.component(language, "dungeon_branch_section", Component.text(room.id() + 1));
        if (room.state() == DungeonMapRoomState.LOCKED) {
            return ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)
                    .withCustomName(messages.component(language, "dungeon_branch_room_locked"))
                    .withLore(List.of(section));
        }
        Material material = here ? Material.COMPASS : switch (room.state()) {
            case CLEARED -> Material.GREEN_STAINED_GLASS_PANE;
            case ACTIVE -> Material.RED_STAINED_GLASS_PANE;
            case AVAILABLE -> Material.YELLOW_STAINED_GLASS_PANE;
            case LOCKED -> throw new IllegalStateException();
        };
        var status = messages.component(language, "dungeon_branch_room_"
                + (here ? "current" : room.state().name().toLowerCase(Locale.ROOT)));
        var role = messages.component(language, "dungeon_branch_role_" + room.role().name().toLowerCase(Locale.ROOT));
        var type = messages.component(language, "dungeon_branch_type_" + room.type().name().toLowerCase(Locale.ROOT));
        var lore = new ArrayList<>(List.of(section, role, messages.component(language, "dungeon_branch_room_style", type)));
        if (action != null) lore.add(messages.component(language, action));
        return ItemStack.of(material).withCustomName(status).withLore(lore);
    }

    private void emergency(Player player, Run run, int room) {
        runs.emergency(player, run, room).thenAccept(success -> {
            if (!success) {
                tell(player, "dungeon_branch_emergency_unavailable");
                return;
            }
            player.closeInventory();
            for (var member : run.members())
                if (member != player) messages.sendSystem(member, sessions.language(member),
                        "dungeon_branch_emergency_announcement", Component.text(player.getUsername()),
                        Component.text(room), messages.component(sessions.language(member), "dungeon_branch_emergency_join")
                                .clickEvent(ClickEvent.runCommand("/dungeon emergency join " + run.id() + " " + room)));
        });
    }

    static ItemStack corridorIcon(ChallengeRuns.MapCorridor corridor, String title) {
        String open = directions(corridor.openDirections());
        String closed = directions(corridor.closedDirections());
        String role;
        if (open.isEmpty()) role = "closed_" + closed;
        else if (closed.isEmpty()) role = "open_" + open;
        else role = "mixed_" + open + "_" + closed;
        Material pane = open.isEmpty() ? Material.GRAY_STAINED_GLASS_PANE : Material.WHITE_STAINED_GLASS_PANE;
        return InventoryMenusPaperArt.icon("cartograph_path_" + role, icon(pane, title));
    }

    private static String directions(int mask) {
        StringBuilder directions = new StringBuilder(4);
        if ((mask & 1) != 0) directions.append('n');
        if ((mask & 2) != 0) directions.append('e');
        if ((mask & 4) != 0) directions.append('s');
        if ((mask & 8) != 0) directions.append('w');
        return directions.toString();
    }

    private static ItemStack icon(Material material, String title) {
        return ItemStack.of(material).withCustomName(Component.text(title));
    }

    void closed(Run run) {
        for (var player : run.members()) {
            CartographHeldDisplay.clear(player, true);
            if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu menu) {
                var view = menu.getTag(MAP_VIEW);
                if (view != null && view.run() == run) menu.removeTag(MAP_VIEW);
            }
        }
        registered.removeIf(binding -> binding.run().equals(run.id()));
    }
}
