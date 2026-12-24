package dev.astralrecord.server.feature.inventory.gui;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Slot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import net.minestom.server.item.Material;

/** Paperのバッグ(8列×3行)と装備メニューの表示位置を、DBの論理スロットに対応させる。 */
final class InventoryMenusLayout {
    static final int COLUMNS = 8;
    static final int ROWS = 3;
    static final int UP = 17, INFO = 26, DOWN = 35;

    static final int PLAYER_STATUS = 0;
    static final int PET = 16;
    static final int MAIN_HAND = 19;
    static final int NAVIGATION = 49;

    record Button(int slot, String role, Material material) {}

    record Placeholder(int slot, String key, Material material) {}

    // 10_plugin/AstralRecord/.../feature/menu/view/screen/MainMenuScreenView.java
    static final List<Button> MAIN =
            List.of(
                    new Button(10, "status", Material.PLAYER_HEAD),
                    new Button(12, "equipment", Material.NETHERITE_CHESTPLATE),
                    new Button(13, "skill", Material.ENCHANTING_TABLE),
                    new Button(14, "currency", Material.PLAYER_HEAD),
                    new Button(16, "settings", Material.COMPARATOR),
                    new Button(20, "adventure", Material.SPYGLASS),
                    new Button(22, "guide", Material.KNOWLEDGE_BOOK),
                    new Button(24, "quest", Material.MAP),
                    new Button(30, "party", Material.IRON_CHAIN),
                    new Button(32, "players", Material.NAME_TAG),
                    new Button(37, "mail", Material.CHEST),
                    new Button(39, "warp", Material.BEACON),
                    new Button(41, "item_protection", Material.SHIELD),
                    new Button(43, "trash", Material.LAVA_BUCKET),
                    new Button(NAVIGATION, "close", Material.BARRIER));

    static final List<Placeholder> FUTURE =
            List.of(
                    new Placeholder(27, "memory_1", Material.HOPPER),
                    new Placeholder(36, "memory_2", Material.HOPPER),
                    new Placeholder(26, "gauge_large", Material.SPAWNER),
                    new Placeholder(35, "gauge_medium", Material.SPAWNER),
                    new Placeholder(44, "gauge_small", Material.SPAWNER));

    static Material panel(int slot) {
        return slot < 9 || slot >= 45 || slot % 9 == 0 || slot % 9 == 8
                ? Material.BLACK_STAINED_GLASS_PANE
                : Material.GRAY_STAINED_GLASS_PANE;
    }

    record EquipmentCell(int gui, Slot slot, Material emptyMaterial, String iconRole) {}

    record Stack(String itemId, long quantity, boolean individual, UUID instanceId) {
        Stack(String itemId, long quantity, boolean individual) {
            this(itemId, quantity, individual, null);
        }
    }

    static Slot bag(int n) {
        return new Slot("BAG", n);
    }

    static Slot hotbar(int n) {
        return new Slot("HOTBAR", n);
    }

    static Slot accessory(int n) {
        return new Slot("ACCESSORY", n);
    }

    // 空き枠のアイコンは gui-icons.json の equipment_slot_* と素材の組み合わせで専用の絵柄になる。
    static final List<EquipmentCell> EQUIPMENT =
            List.of(
                    new EquipmentCell(10, new Slot("SKILLBOOK", 0), Material.BOOK, "equipment_slot_skillbook"),
                    new EquipmentCell(11, new Slot("HEAD", 0), Material.LEATHER_HELMET, "equipment_slot_helmet"),
                    new EquipmentCell(20, new Slot("CHEST", 0), Material.LEATHER_CHESTPLATE, "equipment_slot_chestplate"),
                    new EquipmentCell(21, accessory(0), Material.GLOW_ITEM_FRAME, "equipment_slot_offhand"),
                    new EquipmentCell(23, accessory(1), Material.CHEST_MINECART, "equipment_slot_amulet"),
                    new EquipmentCell(29, new Slot("LEGS", 0), Material.LEATHER_LEGGINGS, "equipment_slot_leggings"),
                    new EquipmentCell(31, accessory(2), Material.FURNACE_MINECART, "equipment_slot_talisman"),
                    new EquipmentCell(32, accessory(7), Material.HOPPER_MINECART, "equipment_slot_core"),
                    new EquipmentCell(33, accessory(3), Material.FURNACE_MINECART, "equipment_slot_talisman"),
                    new EquipmentCell(38, new Slot("FEET", 0), Material.LEATHER_BOOTS, "equipment_slot_boots"),
                    new EquipmentCell(39, accessory(8), Material.TNT_MINECART, "equipment_slot_relic"),
                    new EquipmentCell(40, accessory(4), Material.MINECART, "equipment_slot_charm"),
                    new EquipmentCell(41, accessory(5), Material.MINECART, "equipment_slot_charm"),
                    new EquipmentCell(42, accessory(6), Material.MINECART, "equipment_slot_charm"),
                    new EquipmentCell(43, accessory(9), Material.TNT_MINECART, "equipment_slot_relic"));

    static int maxRow(int capacity) {
        return Math.max(0, (int) Math.ceilDiv((long) capacity, COLUMNS) - ROWS);
    }

    static Slot bagAt(int gui, int row, int capacity) {
        if (gui < 9 || gui > 35 || gui % 9 == 8 || row < 0 || row > maxRow(capacity)) return null;
        long index = (row + (long) gui / 9 - 1) * COLUMNS + gui % 9 + 1;
        return index <= capacity ? bag((int) index) : null;
    }

    static Slot firstEmptyBag(Map<Slot, Stack> slots, int capacity) {
        for (int i = 1; i <= capacity; i++) if (!slots.containsKey(bag(i))) return bag(i);
        return null;
    }

    enum QuickEquipmentScope {
        NONE,
        ARMOR_AND_OFFHAND,
        ALL
    }

    static Slot offhand(Map<Slot, Stack> slots) {
        return slots.containsKey(hotbar(10)) ? hotbar(10) : accessory(0);
    }

    static Slot quickDestination(
            JsonObject master,
            Stack source,
            Map<Slot, Stack> slots,
            int explicitlySelected,
            Predicate<Slot> mergeable,
            QuickEquipmentScope equipmentScope) {
        if (master == null) return null;
        String category = field(master, "category").toUpperCase(Locale.ROOT);
        if (category.equals("EQUIPMENT")) {
            if (!(master.get("equipment") instanceof JsonObject equipment)) return null;
            String slot = field(equipment, "slot").toUpperCase(Locale.ROOT);
            switch (slot) {
                case "HEAD", "CHEST", "LEGS", "FEET" -> {
                    return equipmentScope != QuickEquipmentScope.NONE ? new Slot(slot, 0) : null;
                }
                case "SUBWEAPON", "OFF_HAND" -> {
                    return equipmentScope != QuickEquipmentScope.NONE ? accessory(0) : null;
                }
                case "SKILLBOOK" -> {
                    return equipmentScope == QuickEquipmentScope.ALL ? new Slot(slot, 0) : null;
                }
                case "ACCESSORY" -> {
                    return equipmentScope == QuickEquipmentScope.ALL
                            ? emptyAccessory(field(equipment, "tag"), slots)
                            : null;
                }
                case "WEAPON", "TOOL" -> {}
                default -> {
                    return null;
                }
            }
        } else if (!category.equals("CONSUMABLE") && !category.equals("BUNDLE")) {
            return null;
        }
        if (emptyHotbar(explicitlySelected, slots)) return hotbar(explicitlySelected);
        for (int n = 1; n <= 9; n++) if (emptyHotbar(n, slots)) return hotbar(n);
        long max = master.get("maxStack") instanceof com.google.gson.JsonPrimitive limit ? limit.getAsLong() : 1;
        if (!source.individual() && max > 1) {
            for (int n = 1; n <= 9; n++) {
                Stack other = slots.get(hotbar(n));
                if (other != null
                        && !other.individual()
                        && Objects.equals(other.itemId(), source.itemId())
                        && other.quantity() < max
                        && mergeable.test(hotbar(n))) return hotbar(n);
            }
        }
        return null;
    }

    static Slot scriptureHotbarDestination(Map<Slot, Stack> slots, int preferredHotbar, int heldHotbar) {
        if (emptyHotbar(preferredHotbar, slots)) return hotbar(preferredHotbar);
        if (emptyHotbar(heldHotbar, slots)) return hotbar(heldHotbar);
        for (int n = 1; n <= 9; n++) if (emptyHotbar(n, slots)) return hotbar(n);
        int selected = preferredHotbar >= 1 && preferredHotbar <= 9 ? preferredHotbar : heldHotbar;
        return selected >= 1 && selected <= 9 ? hotbar(selected) : null;
    }

    private static boolean emptyHotbar(int n, Map<Slot, Stack> slots) {
        return n >= 1 && n <= 9 && !slots.containsKey(hotbar(n));
    }

    private static Slot emptyAccessory(String tag, Map<Slot, Stack> slots) {
        int[] candidates =
                switch (tag.toUpperCase(Locale.ROOT)) {
                    case "AMULET" -> new int[] {1};
                    case "TALISMAN" -> new int[] {2, 3};
                    case "CHARM" -> new int[] {4, 5, 6};
                    case "CORE" -> new int[] {7};
                    case "RELIC" -> new int[] {8, 9};
                    default -> new int[] {};
                };
        for (int n : candidates) if (!slots.containsKey(accessory(n))) return accessory(n);
        return null;
    }

    static String field(JsonObject value, String key) {
        JsonElement field = value.get(key);
        return field == null || field.isJsonNull() ? "" : field.getAsString();
    }
}
