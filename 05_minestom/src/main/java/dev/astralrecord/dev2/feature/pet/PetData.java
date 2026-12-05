package dev.astralrecord.dev2.feature.pet;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.entity.EntityType;
import net.minestom.server.item.Material;

/** ペットAPIの所有者、孵化前の非公開情報、ゲーム用バッグの境界を扱う。 */
final class PetData {
    record Cost(String itemId, long amount) {}

    record Species(String id, String name, EntityType entityType, Material icon, List<Cost> hatchMaterials) {}

    record Master(Map<String, Species> species, String facilityId, List<Cost> breedMaterials,
                  List<Cost> reviveMaterials, int maxLevel, int breedMinLevel, String reviveOrbItemId,
                  double initialScale, double matureScale, int matureLevel) {
        static Master parse(JsonObject data) {
            var types = new LinkedHashMap<String, Species>();
            for (JsonElement element : array(data, "species")) {
                JsonObject record = element.getAsJsonObject();
                String id = text(record, "id", "");
                String key = text(record, "entityType", "").toLowerCase(Locale.ROOT);
                EntityType type = EntityType.fromKey(key.contains(":") ? key : "minecraft:" + key);
                if (id.isBlank() || type == null) continue;
                Material icon = Material.fromKey(type.key().asString() + "_spawn_egg");
                types.put(id, new Species(id, text(record, "displayName", id), type,
                        icon == null ? Material.SADDLE : icon, costs(record, "hatchMaterials")));
            }
            JsonObject rules = object(data, "rules");
            JsonObject size = object(rules, "sizeGrowth");
            return new Master(Map.copyOf(types), text(rules, "facilityId", ""),
                    costs(rules, "breedMaterials"), costs(rules, "reviveMaterials"),
                    (int) integer(rules, "maxLevel", 100), (int) integer(rules, "breedMinLevel", 20),
                    normalizeItemId(text(rules, "reviveOrbItemId", "")), number(size, "initialScale", 0.5),
                    number(size, "matureScale", 1), (int) integer(size, "matureLevel", 20));
        }

        double size(Pet pet) {
            double progress = Math.clamp((pet.level() - 1.0) / Math.max(1, matureLevel - 1), 0, 1);
            return pet.size() * (initialScale + (matureScale - initialScale) * progress);
        }
    }

    record Pet(UUID id, String species, String itemId, boolean egg, long version, String name,
               String sex, int level, double size, double health, boolean dead, String collarColor,
               String catType) {
        private static Pet parse(JsonObject data) {
            UUID id = uuid(data, "instanceId");
            if (id == null) return null;
            boolean egg = flag(data, "isEgg");
            // API omits egg details. Ignore them even if an older or misconfigured endpoint returns them.
            JsonObject details = egg ? new JsonObject() : object(data, "details");
            JsonObject appearance = object(details, "appearance");
            double hp = egg ? 0 : Math.clamp(number(details, "healthRatio", 1), 0, 1);
            return new Pet(id, text(data, "speciesId", ""), normalizeItemId(text(data, "itemId", "")), egg,
                    integer(data, "version", 0), text(details, "name", ""), text(details, "sex", ""),
                    egg ? 0 : (int) integer(details, "level", 1), number(details, "size", 1),
                    hp, !egg && (flag(details, "isDead") || hp <= 0), text(appearance, "collarColor", ""),
                    text(appearance, "catType", ""));
        }

        String title(Master master) {
            Species type = master.species().get(species);
            String display = type == null ? species : type.name();
            if (egg) return display + "の魔法の卵";
            return name.isBlank() ? display : name;
        }
    }

    record Account(Master master, UUID equipped, Map<UUID, Pet> pets) {
        static Account parse(Master master, UUID owner, JsonObject data) {
            if (!owner.equals(uuid(data, "accountId"))) throw new IllegalArgumentException("ペットの所有者が一致しません。");
            var pets = new LinkedHashMap<UUID, Pet>();
            for (JsonElement element : array(data, "instances")) {
                JsonObject record = element.getAsJsonObject();
                if (!owner.equals(uuid(record, "accountId"))) continue;
                Pet pet = Pet.parse(record);
                if (pet != null) pets.put(pet.id(), pet);
            }
            return new Account(master, uuid(data, "equippedPetId"), Map.copyOf(pets));
        }

        Pet selected() { return equipped == null ? null : pets.get(equipped); }

        Pet equipped(View view) {
            Entry row = view.equippedPet();
            Pet selected = selected();
            return matches(row, selected) ? selected : null;
        }

        List<Pet> bag(View view) {
            return view.entries().stream()
                    .filter(row -> "BAG".equals(row.container()) && row.instanceId() != null)
                    .sorted(Comparator.comparing(Entry::slot, Comparator.nullsLast(Comparator.naturalOrder())))
                    .map(row -> {
                        Pet pet = pets.get(row.instanceId());
                        return matches(row, pet) ? pet : null;
                    })
                    .filter(pet -> pet != null)
                    .toList();
        }

        Entry bagRow(View view, Pet pet) {
            if (pet == null) return null;
            return view.entries().stream().filter(row -> "BAG".equals(row.container()))
                    .filter(row -> matches(row, pet)).findFirst().orElse(null);
        }
    }

    private PetData() {}

    private static boolean matches(Entry row, Pet pet) {
        return row != null && pet != null && pet.id().equals(row.instanceId()) && row.quantity() == 1
                && (pet.egg() ? "PET_EGG" : "PET").equals(row.instanceType()) && pet.itemId().equals(row.itemId());
    }

    private static List<Cost> costs(JsonObject data, String key) {
        var result = new ArrayList<Cost>();
        for (JsonElement element : array(data, key)) {
            JsonObject cost = element.getAsJsonObject();
            String id = normalizeItemId(text(cost, "itemId", ""));
            long amount = integer(cost, "quantity", 0);
            if (!id.isBlank() && amount > 0) result.add(new Cost(id, amount));
        }
        return List.copyOf(result);
    }

    private static String normalizeItemId(String value) {
        return value.startsWith("item:") ? value.substring("item:".length()) : value;
    }

    static JsonObject object(JsonObject data, String key) {
        JsonElement value = data.get(key);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    private static JsonArray array(JsonObject data, String key) {
        JsonElement value = data.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
    }

    static String text(JsonObject data, String key, String fallback) {
        JsonElement value = data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : fallback;
    }

    private static long integer(JsonObject data, String key, long fallback) {
        JsonElement value = data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsLong() : fallback;
    }

    private static double number(JsonObject data, String key, double fallback) {
        JsonElement value = data.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        double number = value.getAsDouble();
        return Double.isFinite(number) ? number : fallback;
    }

    private static boolean flag(JsonObject data, String key) {
        JsonElement value = data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                && value.getAsBoolean();
    }

    private static UUID uuid(JsonObject data, String key) {
        String value = text(data, key, "");
        return value.isEmpty() ? null : UUID.fromString(value);
    }
}
