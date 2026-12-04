package dev.astralrecord.dev2;

import static dev.astralrecord.dev2.InventoryStore.Slot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/** Paperのバッグ(8列×3行)と装備メニューの表示位置を、DBの論理スロットに対応させる。 */
final class InventoryMenusLayout {
    static final int COLUMNS = 8;
    static final int ROWS = 3;
    static final int UP = 17, INFO = 26, DOWN = 35;

    record EquipmentCell(int gui, Slot slot) {}

    record Stack(String itemId, long quantity, boolean individual) {}

    static Slot bag(int n) {
        return new Slot("BAG", n);
    }

    static Slot hotbar(int n) {
        return new Slot("HOTBAR", n);
    }

    static Slot accessory(int n) {
        return new Slot("ACCESSORY", n);
    }

    static final List<EquipmentCell> EQUIPMENT =
            List.of(
                    new EquipmentCell(11, new Slot("HEAD", 0)),
                    new EquipmentCell(20, new Slot("CHEST", 0)),
                    new EquipmentCell(29, new Slot("LEGS", 0)),
                    new EquipmentCell(38, new Slot("FEET", 0)),
                    new EquipmentCell(10, new Slot("SKILLBOOK", 0)),
                    new EquipmentCell(21, accessory(0)),
                    new EquipmentCell(23, accessory(1)),
                    new EquipmentCell(31, accessory(2)),
                    new EquipmentCell(33, accessory(3)),
                    new EquipmentCell(40, accessory(4)),
                    new EquipmentCell(41, accessory(5)),
                    new EquipmentCell(42, accessory(6)),
                    new EquipmentCell(32, accessory(7)),
                    new EquipmentCell(39, accessory(8)),
                    new EquipmentCell(43, accessory(9)));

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

    static Slot offhand(Map<Slot, Stack> slots) {
        return slots.containsKey(hotbar(10)) ? hotbar(10) : accessory(0);
    }

    static Slot quickDestination(
            JsonObject master,
            Stack source,
            Map<Slot, Stack> slots,
            int explicitlySelected,
            int held,
            Predicate<Slot> mergeable) {
        if (master == null) return null;
        String category = field(master, "category").toUpperCase(Locale.ROOT);
        if (category.equals("EQUIPMENT")) {
            JsonObject equipment = master.getAsJsonObject("equipment");
            if (equipment == null) return null;
            String slot = field(equipment, "slot").toUpperCase(Locale.ROOT);
            switch (slot) {
                case "HEAD", "CHEST", "LEGS", "FEET", "SKILLBOOK" -> {
                    return new Slot(slot, 0);
                }
                case "SUBWEAPON", "OFF_HAND" -> {
                    return accessory(0);
                }
                case "ACCESSORY" -> {
                    return emptyAccessory(field(equipment, "tag"), slots);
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
        if (emptyHotbar(held, slots)) return hotbar(held);
        long max = master.has("maxStack") ? master.get("maxStack").getAsLong() : 1;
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
        for (int n = 1; n <= 9; n++) if (emptyHotbar(n, slots)) return hotbar(n);
        return null;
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
