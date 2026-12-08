package dev.astralrecord.dev2.feature.inventory.persistence;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** テストで使用する最小構成の所持品・装備セット。 */
public final class InventoryStoreFixtures {
    private InventoryStoreFixtures() {}

    public static InventoryStore.View menu(UUID playerId, UUID active, UUID other) throws java.io.IOException {
        var current =
                new InventoryStore.Loadout(
                        new InventoryStore.Preset(active, "A", true), "v", Map.of());
        var alternate =
                new InventoryStore.Loadout(
                        new InventoryStore.Preset(other, "B", false), "v", Map.of());
        return
                new InventoryStore.View(
                        playerId,
                        UUID.randomUUID(),
                        1,
                        1,
                        "novice",
                        id -> null,
                        Map.of(),
                        Map.of(active, current, other, alternate),
                        Map.of(),
                        32);
    }

    public static InventoryStore.View movement(UUID owner, UUID account) throws java.io.IOException {
        var master = JsonParser.parseString("{\"maxStack\":64}").getAsJsonObject();
        var item =
                new InventoryStore.Entry(
                        UUID.randomUUID(),
                        "BAG",
                        1,
                        "health",
                        "consumable",
                        null,
                        null,
                        2,
                        null,
                        "old");
        return
                new InventoryStore.View(
                        owner,
                        account,
                        1,
                        1,
                        "test",
                        id -> master,
                        Map.of(
                                "BAG",
                                new InventoryStore.Container(
                                        UUID.randomUUID(), "BAG", null, null, "old", List.of(item)),
                                "HOTBAR",
                                new InventoryStore.Container(
                                        UUID.randomUUID(), "HOTBAR", 10, null, "old", List.of())),
                        Map.of(),
                        Map.of(),
                        36);
    }

    public static InventoryStore.View mainHandMenus(UUID player, UUID account, boolean moved)
            throws java.io.IOException {
        var equipped = new InventoryStore.Entry(UUID.randomUUID(), "HOTBAR", 2, "blade", "equipment",
                UUID.randomUUID(), "EQUIPMENT", 1, null, "old");
        var blade = new InventoryStore.Entry(UUID.randomUUID(), moved ? "HOTBAR" : "BAG", 1, "blade",
                "equipment", UUID.randomUUID(), "EQUIPMENT", 1, null, "old");
        return new InventoryStore.View(
                player, account, 1, 1, "adventurer", id -> null,
                Map.of(
                        "BAG", new InventoryStore.Container(UUID.randomUUID(), "BAG", 36, null, "old",
                                moved ? List.of() : List.of(blade)),
                        "HOTBAR", new InventoryStore.Container(UUID.randomUUID(), "HOTBAR", 10, null, "old",
                                moved ? List.of(blade, equipped) : List.of(equipped))),
                Map.of(), Map.of(), 36);
    }

    public static InventoryStore.View emptyBag(UUID player) throws java.io.IOException {
        return new InventoryStore.View(player, UUID.randomUUID(), 1, 1, "novice", id -> null,
                Map.of(), Map.of(), Map.of(), 32);
    }

    public static InventoryStore.View fridayLoginReward(UUID player, UUID account, UUID storedOrbEntry) throws java.io.IOException {
        var model = new com.google.gson.JsonObject();
        model.addProperty("id", "40a00002");
        model.addProperty("category", "orb");
        model.addProperty("maxStack", 64);
        var stored = new InventoryStore.Entry(storedOrbEntry, "STORAGE", 1, "40a00002", "orb",
                null, null, 69, null, "entry-version", null);
        var storage = new InventoryStore.Container(UUID.randomUUID(), "STORAGE", 225, null,
                "storage-version", java.util.List.of(stored));
        return new InventoryStore.View(player, account, 1, 1, "adventurer",
                id -> "40a00002".equals(id) ? model : null, java.util.Map.of("STORAGE", storage),
                java.util.Map.of(), java.util.Map.of(), 0);
    }
}
