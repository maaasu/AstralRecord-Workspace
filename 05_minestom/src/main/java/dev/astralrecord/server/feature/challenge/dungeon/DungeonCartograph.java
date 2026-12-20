package dev.astralrecord.server.feature.challenge.dungeon;

import com.google.gson.JsonObject;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.challenge.ChallengeCatalog;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.DungeonMap;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.MapRoom;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.server.feature.challenge.ChallengeType;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.text.MessageCatalog;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.LodestoneTracker;
import net.minestom.server.tag.Tag;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.challenge.ChallengeRuns;

/** 手に持つ装備個体を、現在選択中のキャラクター・挑戦の地図に登録する。 */
public final class DungeonCartograph {
    public static final int REGISTRATION_COST = 75;
    private static final String[] DIRECTION_ROLES = {
            "north", "north_east", "east", "south_east", "south", "south_west", "west", "north_west"
    };
    private static final String[] DIRECTION_FALLBACK = {
            "↑ 北", "↗ 北東", "→ 東", "↘ 南東", "↓ 南", "↙ 南西", "← 西", "↖ 北西"
    };
    private static final Tag<MapView> MAP_VIEW = Tag.Transient("astralrecord.dungeon_map_view");
    private final InventoryActions inventory;
    private final PlayerSessions sessions;
    private final MasterData masters;
    private final ChallengeRuns runs;
    private final MessageCatalog messages;
    private final DungeonArchiveMenu archive;
    private final Set<Binding> registered = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<UUID, UUID> playerAccounts = new java.util.concurrent.ConcurrentHashMap<>();

    public record Binding(UUID run, UUID player, UUID account, UUID equipment) {}

    private record Held(UUID account, String item, UUID equipment, int slot) {}

    private record MapView(Run run, int page, String language, BooleanSupplier hasCartograph) {}

    public DungeonCartograph(
            InventoryActions inventory,
            PlayerSessions sessions,
            MasterData masters,
            ChallengeRuns runs,
            MessageCatalog messages,
            AstralApi api,
            Supplier<ChallengeCatalog> catalogSupplier) {
        this.messages = messages;
        this.inventory = inventory;
        this.sessions = sessions;
        this.masters = masters;
        this.runs = runs;
        this.archive = new DungeonArchiveMenu(api, sessions, masters, messages, catalogSupplier);
        runs.onDungeonMapChanged(this::refreshOpenMaps);
    }

    public boolean rightClick(Player player) {
        if (player.getOpenInventory() != null) return false;
        Held held = held(player);
        if (held == null) return false;
        Run run = runs.find(player).orElse(null);
        boolean inDungeon = isInsideDungeon(player, run);
        if (inDungeon && runs.dungeonMap(player, run) == null) {
            tell(player, "P_7075");
            return true;
        }
        inventory.readLocal(
                player,
                view -> {
                    if (!held.equals(held(player))
                            || !held.account().equals(view.accountId())
                            || player.getOpenInventory() != null) return;
                    trackAccount(player.getUuid(), held.account());
                    Run currentRun = runs.find(player).orElse(null);
                    if (!isInsideDungeon(player, currentRun)) {
                        try {
                            if (!hasRemainingDurability(equipment(held, view))) {
                                tell(player, "P_7104");
                                return;
                            }
                        } catch (IOException failed) {
                            ServerExceptions.report("DungeonCartograph#rightClick", failed);
                            tell(player, "P_7063");
                            return;
                        }
                        var session = sessions.get(player);
                        if (session != null) archive.open(player, session);
                        return;
                    }
                    if (runs.dungeonMap(player, currentRun) == null) {
                        tell(player, "P_7075");
                        return;
                    }
                    try {
                        register(player, currentRun, held, view);
                        var session = sessions.get(player);
                        if (session != null) {
                            openMap(player, currentRun, 0, session.language, () -> held.equals(held(player)));
                        }
                    } catch (IOException failed) {
                        if (!(failed instanceof RegistrationError)) {
                            ServerExceptions.report("DungeonCartograph#rightClick", failed);
                        }
                        tell(player, failed instanceof RegistrationError known ? known.key : "P_7063");
                    }
                },
                failure -> {
                    ServerExceptions.report("DungeonCartograph#readLocal", failure);
                    tell(player, "P_7063");
                });
        return true;
    }

    /** 踏破直後のダンジョン記録をアーカイブの楽観キャッシュへ反映する。 */
    public void recordDungeonClear(UUID playerId, UUID accountId, String dungeonId) {
        if (playerId != null && accountId != null) trackAccount(playerId, accountId);
        archive.recordClear(accountId, dungeonId, Instant.now());
    }

    /** キャラクター切替時に旧アカウントのアーカイブキャッシュを破棄する。 */
    public void clearAccount(UUID accountId) {
        archive.clearAccount(accountId);
    }

    private void trackAccount(UUID playerId, UUID accountId) {
        UUID previous = playerAccounts.put(playerId, accountId);
        if (previous != null && !previous.equals(accountId)) archive.clearAccount(previous);
    }

    private static boolean isInsideDungeon(Player player, Run run) {
        return run != null
                && run.definition().type() == ChallengeType.DUNGEON
                && run.instance() != null
                && run.instance() == player.getInstance()
                && (run.state() == ChallengeRuns.State.COUNTDOWN
                        || run.state() == ChallengeRuns.State.RUNNING
                        || run.state() == ChallengeRuns.State.RESULT);
    }

    private static boolean hasRemainingDurability(JsonObject gear) {
        return gear != null
                && gear.has("durabilityValue")
                && gear.get("durabilityValue").isJsonPrimitive()
                && gear.get("durabilityValue").getAsJsonPrimitive().isNumber()
                && gear.get("durabilityValue").getAsInt() > 0;
    }

    public void tickHeldDisplay(Player player) {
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
                if (hasRemainingDurability(item)) {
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

    public void disconnect(Player player, UUID accountId) {
        CartographHeldDisplay.clear(player, false);
        UUID tracked = playerAccounts.remove(player.getUuid());
        if (tracked != null) archive.clearAccount(tracked);
        if (accountId != null && !accountId.equals(tracked)) archive.clearAccount(accountId);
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

    public static boolean isCartograph(JsonObject master) {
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
        if (!hasRemainingDurability(gear))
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

    public static int remainingAfterRegistration(int durability) throws IOException {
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

    public void openMap(Player player, Run run, int page, String language, BooleanSupplier hasCartograph) {
        openMap(player, run, page, language, hasCartograph, GuiSound.OPEN);
    }

    private void openMap(Player player, Run run, int page, String language, BooleanSupplier hasCartograph, GuiSound openSound) {
        if (!hasCartograph.getAsBoolean()) return;
        var snapshot = runs.dungeonMap(player, run);
        if (snapshot == null) return;
        var view = new MapView(run, page, language, hasCartograph);
        var menu = renderMap(player, view, snapshot);
        if (run.state() != ChallengeRuns.State.RESULT) menu.setTag(MAP_VIEW, view);
        if (BedrockInventoryBridge.open(player, menu) != null && openSound != null) openSound.play(player);
    }

    public static List<MapRoom> emergencyOptions(DungeonMap snapshot) {
        return snapshot == null || snapshot.cooldown() > 0 ? List.of()
                : snapshot.rooms().stream().filter(MapRoom::emergencyTarget).toList();
    }

    /** 通常地図の所持条件を変えず、挑戦操作から旧版の緊急転送だけを利用できるようにする。 */
    public void openEmergencyFromCancel(Player player, Run run, String language, int page, BooleanSupplier allowed) {
        openEmergencyFromCancel(player, run, language, page, allowed, GuiSound.OPEN);
    }

    private void openEmergencyFromCancel(Player player, Run run, String language, int page, BooleanSupplier allowed,
                                         GuiSound openSound) {
        if (!allowed.getAsBoolean() || run.state() != ChallengeRuns.State.RUNNING) {
            GuiSound.DENY.play(player);
            tell(player, "dungeon_branch_emergency_unavailable");
            return;
        }
        var snapshot = runs.dungeonMap(player, run);
        var targets = emergencyOptions(snapshot);
        if (targets.isEmpty()) {
            GuiSound.DENY.play(player);
            tell(player, snapshot != null && snapshot.cooldown() > 0 ? "P_7095" : "dungeon_branch_emergency_unavailable");
            return;
        }
        if (targets.size() == 1) {
            GuiSound.SELECT.play(player);
            emergency(player, run, targets.getFirst().id());
            return;
        }
        if (BedrockInventoryBridge.open(player,
                emergencyChooser(player, run, language, page, allowed, targets, snapshot.currentRoom())) != null
                && openSound != null) openSound.play(player);
    }

    public ActionMenu emergencyChooser(Player player, Run run, String language, int page, BooleanSupplier allowed,
                                List<MapRoom> targets, int currentRoom) {
        int start = Math.clamp(page, 0, (targets.size() - 1) / 45) * 45;
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, messages.component(language, "P_7092"));
        for (int index = start; index < Math.min(start + 45, targets.size()); index++) {
            var room = targets.get(index);
            menu.button(index - start, roomIcon(room, room.id() == currentRoom, language, "dungeon_branch_emergency"),
                    () -> {
                        if (allowed.getAsBoolean()) {
                            GuiSound.SELECT.play(player);
                            emergency(player, run, room.id());
                        } else {
                            GuiSound.DENY.play(player);
                            tell(player, "dungeon_branch_emergency_unavailable");
                        }
                    });
        }
        closeButton(menu, player, language);
        pageButton(menu, 45, "previous", language, start > 0,
                () -> openEmergencyFromCancel(player, run, language, start / 45 - 1, allowed, GuiSound.PAGE));
        pageButton(menu, 53, "next", language, start + 45 < targets.size(),
                () -> openEmergencyFromCancel(player, run, language, start / 45 + 1, allowed, GuiSound.PAGE));
        return menu;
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
                menu.button(room.slot(), mapRoomIcon(player, room, here, language, "dungeon_branch_travel"), () -> {
                    if (view.hasCartograph().getAsBoolean() && runs.teleportToClearedRoom(player, run, room.id())) {
                        GuiSound.SELECT.play(player);
                        player.closeInventory();
                    } else {
                        GuiSound.DENY.play(player);
                    }
                });
            } else if (room.emergencyTarget() && snapshot.cooldown() == 0) {
                menu.button(room.slot(), mapRoomIcon(player, room, here, language, "dungeon_branch_emergency"), () -> {
                    if (view.hasCartograph().getAsBoolean()) {
                        GuiSound.SELECT.play(player);
                        emergency(player, run, room.id());
                    } else {
                        GuiSound.DENY.play(player);
                    }
                });
            } else menu.setItemStack(room.slot(), ActionMenu.control(mapRoomIcon(player, room, here, language, null)));
        }
        menu.setItemStack(47, ActionMenu.control(directionIcon(player.getPosition().yaw(), language)));
        pageButton(menu, 45, "previous", language, page > 0,
                () -> openMap(player, run, page - 1, language, view.hasCartograph(), GuiSound.PAGE));
        pageButton(menu, 51, "next", language, rooms.stream().anyMatch(room -> room.page() > page),
                () -> openMap(player, run, page + 1, language, view.hasCartograph(), GuiSound.PAGE));
        closeButton(menu, player, language);
        if (snapshot.cooldown() > 0)
            menu.setItemStack(52, InventoryMenusPaperArt.icon("processing",
                    ActionMenu.control(icon(Material.CLOCK, "緊急移動まで " + snapshot.cooldown() + " 秒"))));
        menu.button(50, icon(Material.MAP, "地図を更新"),
                () -> openMap(player, run, page, language, view.hasCartograph(), GuiSound.SELECT));
        return menu;
    }

    private ItemStack directionIcon(float yaw, String language) {
        int direction = directionIndex(yaw);
        Component name;
        try {
            name = messages.component(language, "P_" + (7080 + direction));
        } catch (IllegalArgumentException outdatedDictionary) {
            name = Component.text(DIRECTION_FALLBACK[direction], NamedTextColor.AQUA);
        }
        return InventoryMenusPaperArt.icon("cartograph_direction_" + DIRECTION_ROLES[direction],
                ItemStack.of(Material.ARROW).withCustomName(name));
    }

    private static int directionIndex(float yaw) {
        int octant = Math.floorMod((int) Math.floor((yaw + 22.5f) / 45f), 8);
        return (octant + 4) % 8;
    }

    private ItemStack mapRoomIcon(Player player, MapRoom room, boolean here, String language, String action) {
        var text = roomIcon(room, here, language, action);
        Material material = roomMaterial(room, here, true);
        var item = text.builder().material(material).build();
        var facing = player.getPosition().withPitch(0);
        String artRole = mapArtRole(room, here, facing.yaw());
        if (material == Material.RECOVERY_COMPASS && player.getInstance() != null) {
            var target = facing.add(facing.direction().mul(100));
            item = item.with(DataComponents.LODESTONE_TRACKER,
                    new LodestoneTracker(player.getInstance().getDimensionName(), target, false));
        }
        return InventoryMenusPaperArt.icon("cartograph_room_" + artRole, item);
    }

    private static Material roomMaterial(MapRoom room, boolean here, boolean mapMode) {
        if (room.state() == DungeonMapRoomState.LOCKED) {
            return mapMode ? Material.BLACK_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE;
        }
        if (here) {
            return mapMode ? Material.RECOVERY_COMPASS : Material.COMPASS;
        }
        return switch (room.role()) {
            case START -> Material.EMERALD_BLOCK;
            case TREASURE -> Material.CHEST;
            case REST -> Material.EMERALD;
            case ELITE -> Material.IRON_SWORD;
            case BOSS -> Material.WITHER_SKELETON_SKULL;
            case NORMAL -> switch (room.state()) {
                case AVAILABLE -> Material.YELLOW_STAINED_GLASS_PANE;
                case ACTIVE -> mapMode ? Material.ORANGE_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE;
                case CLEARED -> mapMode ? Material.LIME_STAINED_GLASS_PANE : Material.GREEN_STAINED_GLASS_PANE;
                case LOCKED -> Material.BLACK_STAINED_GLASS_PANE;
            };
        };
    }

    private static String mapArtRole(MapRoom room, boolean here, float yaw) {
        if (room.state() == DungeonMapRoomState.LOCKED) return "locked";
        if (here) return "current_" + DIRECTION_ROLES[directionIndex(yaw)];
        return switch (room.role()) {
            case START -> "entrance";
            case TREASURE -> room.state() == DungeonMapRoomState.CLEARED ? "treasure_cleared" : "treasure";
            case REST -> "rest";
            case ELITE -> switch (room.state()) {
                case ACTIVE -> "elite_active";
                case CLEARED -> "elite_cleared";
                default -> "elite";
            };
            case BOSS -> switch (room.state()) {
                case ACTIVE -> "boss_active";
                case CLEARED -> "boss_cleared";
                default -> "boss";
            };
            case NORMAL -> room.state().name().toLowerCase(Locale.ROOT);
        };
    }

    private void closeButton(ActionMenu menu, Player player, String language) {
        var close = ItemStack.of(Material.BARRIER).withCustomName(messages.component(language, "gui_close"))
                .withLore(List.of(messages.component(language, "gui_close_help")));
        menu.button(49, InventoryMenusPaperArt.icon("close", close), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
    }

    private void pageButton(ActionMenu menu, int slot, String role, String language, boolean enabled, Runnable open) {
        var name = messages.component(language, enabled ? "challenge_" + role + "_page" : "gui_page_disabled");
        var base = ItemStack.of(Material.PLAYER_HEAD).withCustomName(name);
        if (!enabled) base = base.withLore(List.of(messages.component(language, "gui_page_disabled_help")));
        var icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled", base);
        if (enabled) menu.button(slot, icon, open);
        else menu.setItemStack(slot, ActionMenu.control(icon));
    }

    private ItemStack roomIcon(MapRoom room, boolean here, String language, String action) {
        var section = messages.component(language, "dungeon_branch_section", Component.text(displaySection(room.id())));
        if (room.state() == DungeonMapRoomState.LOCKED) {
            return ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)
                    .withCustomName(messages.component(language, "dungeon_branch_room_locked"))
                    .withLore(List.of(section));
        }
        Material material = roomMaterial(room, here, action != null);
        var status = messages.component(language, "dungeon_branch_room_"
                + (here ? "current" : room.state().name().toLowerCase(Locale.ROOT)));
        var roleShort = messages.component(language, roleShortKey(room.role()));
        var role = messages.component(language, "dungeon_branch_role_" + room.role().name().toLowerCase(Locale.ROOT));
        var type = messages.component(language, "dungeon_branch_type_" + room.type().name().toLowerCase(Locale.ROOT));
        var title = roleShort.append(Component.text(" - ", NamedTextColor.DARK_GRAY)).append(status);
        var lore = new ArrayList<>(List.of(section, role, messages.component(language, "dungeon_branch_room_style", type)));
        if (action != null) lore.add(messages.component(language, action));
        var base = ItemStack.of(material).withCustomName(title).withLore(lore);
        if (action != null) {
            return InventoryMenusPaperArt.icon("cartograph_room_" + mapArtRole(room, here, 0f), base);
        }
        return base;
    }

    private static String roleShortKey(DungeonLayout.RoomRole role) {
        return switch (role) {
            case START -> "P_7054";
            case NORMAL -> "P_7055";
            case TREASURE -> "dungeon_room_role_treasure";
            case REST -> "dungeon_room_role_rest";
            case ELITE -> "dungeon_room_role_elite";
            case BOSS -> "P_7056";
        };
    }

    private static int displaySection(int roomId) {
        return roomId + 1;
    }

    private void emergency(Player player, Run run, int room) {
        var stillVisiting = BedrockInventoryBridge.watchPageRequest(player);
        runs.emergency(player, run, room).thenAccept(success -> {
            if (!success) {
                GuiSound.DENY.play(player);
                tell(player, "dungeon_branch_emergency_unavailable");
                return;
            }
            if (stillVisiting.getAsBoolean()) player.closeInventory();
            for (var member : run.members())
                if (member != player) messages.sendSystem(member, sessions.language(member),
                        "dungeon_branch_emergency_announcement", Component.text(player.getUsername()),
                        Component.text(displaySection(room)), messages.component(sessions.language(member), "dungeon_branch_emergency_join")
                                .clickEvent(ClickEvent.runCommand("/dungeon emergency join " + run.id() + " " + room)));
        });
    }

    public static ItemStack corridorIcon(ChallengeRuns.MapCorridor corridor, String title) {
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

    public void closed(Run run) {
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
