package dev.astralrecord.dev2;

import static dev.astralrecord.dev2.InventoryMenusLayout.*;
import static dev.astralrecord.dev2.InventoryStore.Slot;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

final class InventoryMenus {
    record Data(InventoryStore.View view, MasterData.Snapshot masters, String language) {}

    sealed interface Change permits Move, ApplyPreset {}

    record Move(Slot from, Slot to) implements Change {}

    record ApplyPreset(UUID id) implements Change {}

    @FunctionalInterface
    interface Dispatch {
        void run(
                Player player,
                AbstractInventory expectedScreen,
                InventoryStore.View shown,
                Change change,
                Consumer<Data> render);
    }

    private enum Screen {
        BAG,
        EQUIPMENT,
        PRESETS,
        CONFIRM
    }

    private static final Tag<String> PROJECTED = Tag.String("astralrecord.projected_item");
    private static final Tag<Boolean> NATIVE_BAG = Tag.Boolean("astralrecord.bag_display");
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.legacyAmpersand();
    private static final int PRESETS_PER_PAGE = 27;

    private static final class State {
        final Data data;
        final Map<Slot, Stack> cells = new HashMap<>();
        final Map<Slot, UUID> instances = new HashMap<>();
        final Map<Slot, InventoryStore.Entry> entries = new HashMap<>();
        ActionMenu menu;
        Screen screen;
        int row, presetPage, preferredHotbar;
        boolean arranging, pending;
        Slot source;

        State(Data data) {
            this.data = data;
            for (var entry : data.view().entries()) {
                if (!"BAG".equals(entry.container()) && !"HOTBAR".equals(entry.container()))
                    continue;
                Integer index = entry.slot();
                if (index == null || index < 1) continue;
                Slot slot = new Slot(entry.container(), index);
                entries.put(slot, entry);
                if (entry.instanceId() != null) instances.put(slot, entry.instanceId());
                cells.put(
                        slot,
                        new Stack(entry.itemId(), entry.quantity(), entry.instanceId() != null));
            }
            for (var entry : data.view().equipped()) {
                cells.put(entry.slot(), new Stack(entry.itemId(), 1, true));
                instances.put(entry.slot(), entry.instanceId());
            }
        }
    }

    private final Dispatch dispatch;
    private final JsonObject ja, en;
    private final Map<Player, State> states = new ConcurrentHashMap<>();

    InventoryMenus(Path root, Dispatch dispatch) throws IOException {
        this.dispatch = dispatch;
        Path lang = root.resolve("config/lang");
        ja =
                JsonParser.parseString(Files.readString(lang.resolve("inventory-ja.json")))
                        .getAsJsonObject();
        Path english = lang.resolve("inventory-en.json");
        en =
                Files.isRegularFile(english)
                        ? JsonParser.parseString(Files.readString(english)).getAsJsonObject()
                        : new JsonObject();
    }

    void openBag(Player player) {
        open(player, Screen.BAG);
    }

    void openEquipment(Player player) {
        open(player, Screen.EQUIPMENT);
    }

    void openPresets(Player player) {
        open(player, Screen.PRESETS);
    }

    private void open(Player player, Screen screen) {
        AbstractInventory previous = player.getOpenInventory();
        dispatch.run(
                player,
                previous,
                null,
                null,
                data -> {
                    if (!player.isOnline() || player.getOpenInventory() != previous) return;
                    State current = replaceData(player, data);
                    draw(player, current, screen);
                });
    }

    /** キャラ復元または保存ACK後の再取得で呼ぶ。DBから取得した状態だけを表示する。 */
    void projectBag(Player player, Data data) {
        State previous = states.get(player);
        boolean redisplay =
                previous != null
                        && previous.menu != null
                        && previous.menu == player.getOpenInventory();
        State next = replaceData(player, data);
        if (redisplay)
            draw(
                    player,
                    next,
                    previous.screen == Screen.CONFIRM ? Screen.PRESETS : previous.screen);
    }

    private State replaceData(Player player, Data data) {
        State next = new State(data);
        State previous = states.put(player, next);
        if (previous != null) next.row = Math.min(previous.row, maxRow(data.view().bagCapacity()));
        renderNative(player, next);
        return next;
    }

    void forget(Player player) {
        states.remove(player);
    }

    void invalidate(Player player) {
        State old = states.remove(player);
        if (old != null && old.menu != null && player.getOpenInventory() == old.menu)
            player.closeInventory();
        for (int slot = 9; slot <= 35; slot++) {
            if (Boolean.TRUE.equals(player.getInventory().getItemStack(slot).getTag(NATIVE_BAG)))
                player.getInventory().setItemStack(slot, ItemStack.AIR);
        }
    }

    private void renderNative(Player p, State s) {
        for (int slot = 9; slot <= 35; slot++) {
            ItemStack existing = p.getInventory().getItemStack(slot);
            if (!existing.isAir() && !Boolean.TRUE.equals(existing.getTag(NATIVE_BAG))) continue;
            Slot db = bagAt(slot, s.row, s.data.view().bagCapacity());
            ItemStack item = ItemStack.AIR;
            if (slot == UP && s.row > 0) item = control(s, Material.ARROW, "up");
            else if (slot == DOWN && s.row < maxRow(s.data.view().bagCapacity()))
                item = control(s, Material.ARROW, "down");
            else if (slot == INFO) item = bagInfo(s).withLore(text(msg(s, "open_bag")));
            else if (db != null && s.cells.containsKey(db)) item = stack(s, db);
            if (!item.isAir())
                item = item.withTag(PROJECTED, "bag_display").withTag(NATIVE_BAG, true);
            p.getInventory().setItemStack(slot, item);
        }
    }

    /** 正規化済みスロットのみを受け取る。クリックパケットのアイテム情報を保存に使わない。 */
    boolean clickNative(Player p, int slot) {
        State s = states.get(p);
        if (s == null || s.pending) return false;
        AbstractInventory open = p.getOpenInventory();
        if (open != null && open != s.menu) return false;
        if (slot >= 9 && slot <= 35) {
            ItemStack display = p.getInventory().getItemStack(slot);
            if (!display.isAir() && !Boolean.TRUE.equals(display.getTag(NATIVE_BAG))) return false;
            if (slot == UP || slot == DOWN) scroll(p, s, slot == UP ? -1 : 1);
            else if (slot == INFO) draw(p, s, Screen.BAG);
            else {
                Slot db = bagAt(slot, s.row, s.data.view().bagCapacity());
                if (db != null) clickSlot(p, s, db);
            }
            return true;
        }
        Slot mapped =
                switch (slot) {
                    case PlayerInventoryUtils.HELMET_SLOT -> new Slot("HEAD", 0);
                    case PlayerInventoryUtils.CHESTPLATE_SLOT -> new Slot("CHEST", 0);
                    case PlayerInventoryUtils.LEGGINGS_SLOT -> new Slot("LEGS", 0);
                    case PlayerInventoryUtils.BOOTS_SLOT -> new Slot("FEET", 0);
                    case PlayerInventoryUtils.OFFHAND_SLOT -> offhand(s.cells);
                    default -> slot >= 0 && slot < 9 ? hotbar(slot + 1) : null;
                };
        if (mapped == null) return false;
        clickSlot(p, s, mapped);
        return true;
    }

    private void draw(Player p, State s, Screen screen) {
        s.screen = screen;
        if (screen == Screen.BAG) drawBag(p, s);
        else if (screen == Screen.EQUIPMENT) drawEquipment(p, s);
        else drawPresets(p, s);
    }

    private void scroll(Player p, State s, int delta) {
        s.row = Math.clamp(s.row + delta, 0, maxRow(s.data.view().bagCapacity()));
        renderNative(p, s);
        if (p.getOpenInventory() != null
                && p.getOpenInventory() == s.menu
                && s.screen == Screen.BAG) drawBag(p, s);
    }

    private ActionMenu makeMenu(State s, InventoryType size, String titleKey) {
        ActionMenu menu = new ActionMenu(size, Component.text(msg(s, titleKey)));
        s.menu = menu;
        return menu;
    }

    private void drawBag(Player p, State s) {
        ActionMenu menu = makeMenu(s, InventoryType.CHEST_6_ROW, "bag");
        for (int i = 0; i < 9; i++) addCell(menu, i, p, s, hotbar(i + 1));
        for (int i = 9; i <= 35; i++) {
            Slot slot = bagAt(i, s.row, s.data.view().bagCapacity());
            if (slot != null) addCell(menu, i, p, s, slot);
        }
        if (s.row > 0) menu.button(UP, control(s, Material.ARROW, "up"), () -> scroll(p, s, -1));
        if (s.row < maxRow(s.data.view().bagCapacity()))
            menu.button(DOWN, control(s, Material.ARROW, "down"), () -> scroll(p, s, 1));
        menu.setItemStack(INFO, bagInfo(s));
        addCell(menu, 36, p, s, offhand(s.cells));
        menu.button(
                45,
                control(s, Material.IRON_CHESTPLATE, "open_equipment"),
                () -> draw(p, s, Screen.EQUIPMENT));
        addModeButton(menu, 49, p, s);
        menu.button(
                53, control(s, Material.BOOKSHELF, "presets"), () -> draw(p, s, Screen.PRESETS));
        p.openInventory(menu);
    }

    private void drawEquipment(Player p, State s) {
        ActionMenu menu = makeMenu(s, InventoryType.CHEST_6_ROW, "equipment");
        addCell(menu, 19, p, s, hotbar(p.getHeldSlot() + 1));
        for (var cell : EQUIPMENT) {
            Slot slot = cell.slot().equals(accessory(0)) ? offhand(s.cells) : cell.slot();
            addCell(menu, cell.gui(), p, s, slot);
        }
        menu.button(45, control(s, Material.CHEST, "bag"), () -> draw(p, s, Screen.BAG));
        addModeButton(menu, 49, p, s);
        menu.button(
                53, control(s, Material.BOOKSHELF, "presets"), () -> draw(p, s, Screen.PRESETS));
        p.openInventory(menu);
    }

    private void addModeButton(ActionMenu menu, int slot, Player p, State s) {
        String key = s.arranging ? "quick" : "sort";
        String help = s.source == null ? "sort_help" : "sort_destination";
        menu.button(
                slot,
                control(s, Material.HOPPER, key).withLore(text(msg(s, help))),
                () -> {
                    s.arranging = !s.arranging;
                    s.source = null;
                    s.preferredHotbar = 0;
                    draw(p, s, s.screen);
                });
    }

    private void addCell(ActionMenu menu, int gui, Player p, State s, Slot cell) {
        ItemStack item = stack(s, cell);
        if (cell.equals(s.source)
                || cell.type().equals("HOTBAR") && cell.index() == s.preferredHotbar)
            item = item.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        menu.button(gui, item, () -> clickSlot(p, s, cell));
    }

    private void clickSlot(Player p, State s, Slot cell) {
        if (states.get(p) != s || s.pending) return;
        boolean occupied = s.cells.containsKey(cell);
        if (s.arranging) {
            if (s.source == null) {
                if (!occupied) {
                    tell(p, s, "nothing");
                    return;
                }
                s.source = cell;
                redraw(p, s);
            } else if (s.source.equals(cell)) {
                s.source = null;
                redraw(p, s);
            } else {
                change(p, s, new Move(s.source, cell));
            }
            return;
        }
        if ("HOTBAR".equals(cell.type()) && cell.index() <= 9 && !occupied) {
            s.preferredHotbar = s.preferredHotbar == cell.index() ? 0 : cell.index();
            if (s.preferredHotbar > 0) {
                p.setHeldItemSlot((byte) (cell.index() - 1));
                p.sendMessage(text(msg(s, "selected_hotbar", "n", cell.index())));
            }
            redraw(p, s);
            return;
        }
        if (!occupied) {
            tell(p, s, "select_source");
            return;
        }
        if ("BAG".equals(cell.type())) {
            Stack source = s.cells.get(cell);
            JsonObject master =
                    source.itemId() == null ? null : s.data.masters().item(source.itemId());
            Slot target =
                    quickDestination(
                            master,
                            source,
                            s.cells,
                            s.preferredHotbar,
                            p.getHeldSlot() + 1,
                            candidate -> canMerge(s, cell, candidate));
            if (target == null) {
                tell(
                        p,
                        s,
                        master != null && field(master, "category").equalsIgnoreCase("material")
                                ? "not_quick"
                                : "no_destination");
                return;
            }
            change(p, s, new Move(cell, target));
        } else {
            Slot target = returnTarget(s, cell);
            if (target == null) {
                tell(p, s, "bag_empty");
                return;
            }
            change(p, s, new Move(cell, target));
        }
    }

    private boolean canMerge(State s, Slot from, Slot to) {
        var source = s.entries.get(from);
        var destination = s.entries.get(to);
        return source != null && destination != null && s.data.view().canMerge(source, destination);
    }

    private Slot returnTarget(State s, Slot from) {
        for (int i = 1; i <= s.data.view().bagCapacity(); i++) {
            Slot next = bag(i);
            if (canMerge(s, from, next)) return next;
        }
        return firstEmptyBag(s.cells, s.data.view().bagCapacity());
    }

    private void redraw(Player player, State state) {
        if (state.menu != null && player.getOpenInventory() == state.menu)
            draw(player, state, state.screen);
    }

    private void change(Player player, State shown, Change change) {
        if (shown.pending || states.get(player) != shown) return;
        shown.pending = true;
        AbstractInventory expected = player.getOpenInventory();
        boolean ownScreen = shown.menu != null && shown.menu == expected;
        Screen next = shown.screen == Screen.CONFIRM ? Screen.EQUIPMENT : shown.screen;
        dispatch.run(
                player,
                expected,
                shown.data.view(),
                change,
                data -> {
                    if (!player.isOnline()) return;
                    State fresh = replaceData(player, data);
                    fresh.arranging = shown.arranging;
                    if (ownScreen && player.getOpenInventory() == expected)
                        draw(player, fresh, next);
                });
    }

    private void drawPresets(Player p, State s) {
        var presets = s.data.view().presets();
        int pages = Math.max(1, Math.ceilDiv(presets.size(), PRESETS_PER_PAGE));
        s.presetPage = Math.clamp(s.presetPage, 0, pages - 1);
        ActionMenu menu = makeMenu(s, InventoryType.CHEST_6_ROW, "presets");
        for (int i = 0;
                i < PRESETS_PER_PAGE && i + s.presetPage * PRESETS_PER_PAGE < presets.size();
                i++) {
            int index = i + s.presetPage * PRESETS_PER_PAGE;
            var preset = presets.get(index);
            String name =
                    preset.name() == null || preset.name().isBlank()
                            ? msg(s, "preset_name", "n", index + 1)
                            : preset.name();
            boolean active = preset.active();
            ItemStack button =
                    item(active ? Material.WRITABLE_BOOK : Material.BOOK, name)
                            .withLore(text(msg(s, active ? "active" : "wear_help")));
            if (active) menu.setItemStack(i + 9, button);
            else menu.button(i + 9, button, () -> confirmPreset(p, s, preset.id(), name));
        }
        if (presets.isEmpty()) menu.setItemStack(22, control(s, Material.PAPER, "no_presets"));
        if (s.presetPage > 0)
            menu.button(
                    45,
                    control(s, Material.ARROW, "prev"),
                    () -> {
                        s.presetPage--;
                        drawPresets(p, s);
                    });
        if (s.presetPage + 1 < pages)
            menu.button(
                    53,
                    control(s, Material.ARROW, "next"),
                    () -> {
                        s.presetPage++;
                        drawPresets(p, s);
                    });
        menu.button(49, control(s, Material.CHEST, "back"), () -> draw(p, s, Screen.EQUIPMENT));
        p.openInventory(menu);
    }

    private void confirmPreset(Player p, State s, UUID id, String name) {
        s.screen = Screen.CONFIRM;
        ActionMenu menu = makeMenu(s, InventoryType.CHEST_3_ROW, "confirm_preset");
        menu.setItemStack(13, item(Material.BOOK, name).withLore(text(msg(s, "wear_help"))));
        menu.button(
                11, control(s, Material.LIME_DYE, "wear"), () -> change(p, s, new ApplyPreset(id)));
        menu.button(15, control(s, Material.ARROW, "back"), () -> draw(p, s, Screen.PRESETS));
        p.openInventory(menu);
    }

    private ItemStack stack(State s, Slot cell) {
        Stack stack = s.cells.get(cell);
        String title = slotTitle(s, cell);
        if (stack == null)
            return item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, title)
                    .withLore(text(msg(s, "empty")));
        JsonObject def = stack.itemId() == null ? null : s.data.masters().item(stack.itemId());
        String id = def == null ? "" : field(def, "icon").toLowerCase(Locale.ROOT);
        Material material = id.isEmpty() ? null : Material.fromKey(id);
        if (material == null || material == Material.AIR) material = Material.PAPER;
        String name = def == null ? "" : field(def, "name");
        if (name.isBlank()) name = stack.itemId() == null ? title : stack.itemId();
        List<Component> lore = new ArrayList<>();
        if (def != null && def.has("lore") && def.get("lore").isJsonArray())
            for (var line : def.getAsJsonArray("lore"))
                if (line.isJsonPrimitive()) lore.add(text(line.getAsString()));
        lore.add(text(title));
        lore.add(text(msg(s, "quantity", "amount", stack.quantity())));
        UUID instance = s.instances.get(cell);
        if (instance != null)
            lore.add(text(msg(s, "instance", "id", instance.toString().substring(24))));
        int amount = (int) Math.clamp(stack.quantity(), 1L, (long) material.maxStackSize());
        ItemStack item = ItemStack.of(material, amount).withCustomName(text(name)).withLore(lore);
        if (def != null && def.has("customModelData") && !def.get("customModelData").isJsonNull()) {
            int model = def.get("customModelData").getAsInt();
            if (model > 0)
                item =
                        item.with(
                                DataComponents.CUSTOM_MODEL_DATA,
                                new CustomModelData(
                                        List.of((float) model), List.of(), List.of(), List.of()));
        }
        return item;
    }

    private String slotTitle(State s, Slot slot) {
        return switch (slot.type()) {
            case "BAG" -> msg(s, "bag_slot", "n", slot.index());
            case "HOTBAR" ->
                    slot.index() == 10
                            ? msg(s, "accessory_0")
                            : msg(s, "hotbar_slot", "n", slot.index());
            case "ACCESSORY" -> msg(s, "accessory_" + slot.index());
            default -> msg(s, slot.type());
        };
    }

    private ItemStack bagInfo(State s) {
        int size = s.data.view().bagCapacity();
        return item(
                Material.BOOK,
                msg(
                        s,
                        "bag_info",
                        "first",
                        size == 0 ? 0 : s.row * COLUMNS + 1,
                        "last",
                        Math.min((long) (s.row + ROWS) * COLUMNS, size),
                        "total",
                        size));
    }

    private String msg(State s, String key, Object... pairs) {
        JsonObject dict = "en".equals(s.data.language()) && en.has(key) ? en : ja;
        String result = dict.get(key).getAsString();
        for (int i = 0; i < pairs.length; i += 2)
            result = result.replace("{" + pairs[i] + "}", String.valueOf(pairs[i + 1]));
        return result;
    }

    private void tell(Player p, State s, String key) {
        p.sendMessage(text(msg(s, key)));
    }

    private ItemStack control(State s, Material material, String key) {
        return item(material, msg(s, key));
    }

    private static ItemStack item(Material material, String name) {
        return ItemStack.of(material).withCustomName(text(name));
    }

    private static Component text(String value) {
        return COLORS.deserialize(value.replace('§', '&')).decoration(TextDecoration.ITALIC, false);
    }
}
