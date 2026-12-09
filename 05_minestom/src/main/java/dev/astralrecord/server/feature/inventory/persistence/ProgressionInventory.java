package dev.astralrecord.server.feature.inventory.persistence;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.ProgressionPreset;
import dev.astralrecord.server.feature.inventory.orb.OrbEnchantments;
import dev.astralrecord.server.feature.inventory.orb.OrbRules;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.time.Instant;
import java.util.*;

/** バッグ・ホットバー・選択装備の置換を、他の所持欄と個体の所有関係を保って作成する。 */
public final class ProgressionInventory {
    private static final List<String> ACCESSORIES = List.of("OFF_HAND", "AMULET", "TALISMAN_1", "TALISMAN_2",
            "CHARM_1", "CHARM_2", "CHARM_3", "CORE", "RELIC_1", "RELIC_2");
    private final MasterData.Snapshot masters;
    private final View original;
    private final Map<UUID, JsonObject> instances;
    private final Set<UUID> available = new LinkedHashSet<>();
    private final Map<Slot, Entry> slots = new LinkedHashMap<>();

    public ProgressionInventory(View view, MasterData.Snapshot masters) throws IOException {
        this.original = view;
        this.masters = masters;
        instances = new HashMap<>(view.equipmentInstances);
        available.addAll(view.currentGear().values());
        for (var row : view.entries())
            if ("EQUIPMENT".equals(row.instanceType())) available.add(row.instanceId());
        // 保管庫等に残る個体はプリセットによる再利用・削除の対象に含めない。
        for (var container : view.containers.values()) {
            if (Set.of("BAG", "HOTBAR", "EQUIP_SLOT", "ACCESSORY_SLOT").contains(container.type())) continue;
            for (var entry : container.rows()) available.remove(entry.instanceId());
        }
    }

    public record Plan(View before, View after, JsonObject sections) {
        public void confirm(JsonObject ack) throws IOException {
            InventoryStoreSnapshot.acknowledge(before, after, sections, ack);
        }
    }

    public Plan prepare(ProgressionPreset.Checkpoint checkpoint, int level, JsonObject clazz, UUID operation)
            throws IOException {
        var view = original.withClassLevels(text(clazz, "id"), level, checkpoint.classLevel(), clazz);
        var bag = InventoryItemGrant.container(view, "BAG");
        var hotbar = InventoryItemGrant.container(view, "HOTBAR");
        if (!bag.enabled() || !hotbar.enabled()) throw new InvalidMove("バッグまたはホットバーが無効です");
        var capacity = bag.capacity() == null ? view.normalCapacity : Math.min(view.normalCapacity, bag.capacity());
        var pets = view.entries().stream().filter(e -> e.instanceId() != null &&
                ("PET".equals(e.instanceType()) || "PET_EGG".equals(e.instanceType()))).toList();
        var rules = new HashMap<String, ProgressionPresetHoldingPlan.StackRule>();
        for (var holdings : List.of(checkpoint.hotbar(), checkpoint.inventory())) {
            for (var holding : holdings) {
                var item = model(holding.item());
                String category = text(item, "category").toLowerCase(Locale.ROOT);
                if (Set.of("pet", "pet_egg", "currency", "unknown").contains(category))
                    throw new InvalidMove("プリセットで配置できないアイテムです");
                rules.put(holding.item(), new ProgressionPresetHoldingPlan.StackRule(
                        Math.max(1, Objects.requireNonNullElse(integer(item, "maxStack"), 1)), category.equals("equipment")));
            }
        }
        var plan = ProgressionPresetHoldingPlan.plan(checkpoint.hotbar(), checkpoint.inventory(), rules, capacity, pets.size());
        if (plan.status() == ProgressionPresetHoldingPlan.Status.BAG_FULL) throw new BagFull();
        if (plan.status() != ProgressionPresetHoldingPlan.Status.READY) throw new InvalidMove("所持品の配置が不正です");
        boolean twoHand = false, offHand = false;
        for (var gear : checkpoint.equipment()) {
            var item = model(gear.item());
            var definition = item.getAsJsonObject("equipment");
            if (definition == null) throw new InvalidMove("装備マスターを確認できません");
            if (gear.slot().equals("MAIN_HAND")) {
                if (!"WEAPON".equals(text(definition, "slot"))) throw new InvalidMove("主武器の部位が不正です");
                twoHand = "TWO".equalsIgnoreCase(text(definition, "handType"));
            }
            offHand |= gear.slot().equals("OFF_HAND");
            place(gearSlot(gear.slot()), item, 1, gear.enhanceLevel(), gear.enchants());
        }
        if (twoHand && offHand) throw new InvalidMove("両手武器とオフハンドは併用できません");
        for (var row : plan.hotbar()) place(new Slot("HOTBAR", row.slot()), model(row.item()), row.amount(), 0, List.of());
        for (var row : plan.bag()) place(new Slot("BAG", row.slot()), model(row.item()), row.amount(), 0, List.of());
        for (int i = 0; i < pets.size(); i++) {
            var dest = new Slot("BAG", plan.petSlots().get(i));
            var pet = pets.get(i);
            slots.put(dest, pet.at(dest, pet.quantity(), pet.id()));
        }
        // 旧版の枠番号のない行も置き換える。ペット個体は上で明示的に新しい枠へ退避済み。
        var assigned = new HashMap<String, Container>();
        for (var c : List.of(bag, hotbar))
            assigned.put(c.type(), c.withRows(c.rows().stream().filter(row -> row.slot() != null && row.slot() > 0).toList()));
        view = view.withContainers(assigned).withInstances(instances);
        var changed = new InventoryStorePlan(view, operation).replaceProgressionSlots(slots);
        // 破棄対象を指すスロットだけを外す。今回のバッグ・装備欄にない個体は維持する。
        var loadouts = new HashMap<>(changed.loadouts);
        loadouts.replaceAll((id, loadout) -> {
            var kept = new HashMap<>(loadout.slots());
            return kept.values().removeIf(available::contains)
                    ? new Loadout(loadout.preset(), loadout.version(), Map.copyOf(kept)) : loadout;
        });
        var removed = new HashSet<>(changed.discardedEquipment);
        removed.addAll(available);
        var after = changed.withState(changed.containers, loadouts, removed, changed.discardedPets);
        return new Plan(original, after, InventoryStoreSnapshot.payload(original, after));
    }

    public static final class BagFull extends IOException {}

    private JsonObject model(String item) throws IOException {
        var model = masters.item(item.substring("item:".length()));
        if (model == null) throw new InvalidMove("アイテムマスターを確認できません: " + item);
        return model;
    }

    private static Slot gearSlot(String name) {
        if (name.equals("MAIN_HAND")) return new Slot("HOTBAR", 1);
        int index = ACCESSORIES.indexOf(name);
        return index >= 0 ? new Slot("ACCESSORY", index) : new Slot(name, 0);
    }

    private void place(Slot slot, JsonObject item, int amount, int level, List<ProgressionPreset.Enchant> configured)
            throws IOException {
        String id = text(item, "id"), category = text(item, "category");
        UUID instanceId = null;
        if (category.equalsIgnoreCase("equipment")) {
            var equipment = item.getAsJsonObject("equipment");
            if (equipment == null || NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(id))
                throw new InvalidMove("専用の作成処理が必要な装備です");
            var enchants = new JsonArray();
            for (var spec : configured) {
                var master = masters.enchant(spec.enchantMasterId().substring("enchant:".length()));
                if (master == null || !(equipment.get("enchant") instanceof JsonObject settings)
                        || configured.size() > settings.get("maxSlots").getAsInt()) throw new InvalidMove("付与効果が不正です");
                enchants.add(OrbEnchantments.presetEffect(equipment, master, spec.effectId(), spec.value(), enchants.size()));
            }
            var previous = original.entryAt(slot);
            if (previous != null && available.contains(previous.instanceId())
                    && matches(previous.instanceId(), id, level, enchants)) instanceId = previous.instanceId();
            if (instanceId == null)
                instanceId = available.stream().filter(candidate -> matches(candidate, id, level, enchants)).findFirst().orElse(null);
            if (instanceId == null) {
                instanceId = UUID.randomUUID();
                var instance = InventoryEquipmentCreation.create(item, instanceId, original.account, Instant.now().toString());
                var target = new OrbRules.Target(instanceId, item, instance, false);
                if (level > OrbRules.reachableEnhanceLevel(target)) throw new InvalidMove("装備の強化段階が不正です");
                instance = OrbRules.withEnhanceLevel(target, level);
                instance.add("enchants", enchants);
                instances.put(instanceId, instance);
            } else available.remove(instanceId);
        }
        var dest = slot.mirror();
        var old = original.entryAt(slot);
        var entry = old != null && Objects.equals(old.instanceId(), instanceId) && id.equalsIgnoreCase(old.itemId())
                && category.equalsIgnoreCase(old.category()) && (old.metadata() == null || instanceId != null)
                ? old.withQuantity(amount) : new Entry(UUID.randomUUID(), dest.type(), dest.index(),
                        id, category, instanceId, instanceId == null ? null : "EQUIPMENT", amount, null, null);
        slots.put(slot, entry);
    }

    private boolean matches(UUID instance, String item, int level, JsonArray desired) {
        var existing = instances.get(instance);
        if (existing == null || !item.equalsIgnoreCase(text(existing, "itemId"))
                || !Objects.equals(integer(existing, "durabilityMax"), integer(existing, "durabilityValue"))
                || !Objects.equals(integer(existing, "enhanceLevel"), level)
                || !Objects.equals(integer(existing, "transcendenceRank"), 0) || !array(existing,"runes").isEmpty()) return false;
        var enchants = array(existing, "enchants");
        if (enchants.size() != desired.size()) return false;
        for (var raw : desired) {
            var wanted = raw.getAsJsonObject();
            if (enchants.asList().stream().map(e -> e.getAsJsonObject()).noneMatch(actual ->
                    List.of("slotIndex","enchantMasterId","effectId","status","type","value").stream()
                            .allMatch(key -> Objects.equals(actual.get(key), wanted.get(key))))) return false;
        }
        return true;
    }
}
