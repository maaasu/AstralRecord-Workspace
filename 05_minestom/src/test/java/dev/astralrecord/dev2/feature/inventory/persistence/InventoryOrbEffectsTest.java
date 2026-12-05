package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.feature.orb.OrbPayments;
import dev.astralrecord.dev2.feature.orb.OrbRules;
import dev.astralrecord.dev2.feature.orb.OrbRules.RuneChoice;
import dev.astralrecord.dev2.feature.orb.OrbRules.Target;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public final class InventoryOrbEffectsTest {
    private static final String VERSION = "2026-12-05T01:00:00";
    private final UUID player = UUID.randomUUID();
    private final UUID account = UUID.randomUUID();
    private final UUID instance = UUID.randomUUID();

    @Test
    public void enhancementUsesRankCapAndOnlyTheBoostNeededForOneHundredPercent() throws Exception {
        var master = gear();
        var equipment = instance(1, 1);
        var target = new Target(instance, master, equipment, false);
        var orb = orb("raise", 0, """
                {"type":"ENHANCE","rank":1,"targetSlots":["HEAD"]}
                """);
        var plan = OrbRules.plan(orb, target, null, 20);
        assertNotNull(plan);
        assertEquals(1, plan.boosts());
        assertEquals(1d, plan.rate().doubleValue(), 0d);

        var view = inventory(equipment, List.of(entry("BAG", 1, "raise", "orb", 1),
                entry("BAG", 2, OrbRules.BOOST_ITEM, "orb", 5)), List.of(), List.of());
        var updated = OrbPayments.apply(view, plan, null, OrbRules.apply(plan, null, new Random(0)));
        assertEquals(0, OrbPayments.owned(updated, "raise"));
        assertEquals(4, OrbPayments.owned(updated, OrbRules.BOOST_ITEM));
        assertEquals(Integer.valueOf(1), updated.container("BAG").rows().getFirst().slot());
        assertEquals(2, OrbRules.number(updated.equipmentInstance(instance), "enhanceLevel"));
        assertEquals(107, OrbRules.number(updated.equipmentInstance(instance), "durabilityMax"));
        assertEquals(47, OrbRules.number(updated.equipmentInstance(instance), "durabilityValue"));
        assertEquals(1, OrbRules.number(view.equipmentInstance(instance), "enhanceLevel"));
        var payload = InventoryStoreSnapshot.payload(view, updated);
        assertEquals(1, payload.getAsJsonArray("inventories").size());
        var savedEquipment = payload.getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertEquals(instance.toString(), savedEquipment.get("equipmentInstanceId").getAsString());
        assertEquals(VERSION, savedEquipment.get("expectedUpdatedAt").getAsString());
        assertEquals(2, savedEquipment.get("enhanceLevel").getAsInt());
        master.getAsJsonObject("equipment").getAsJsonObject("enhance").getAsJsonArray("levels")
                .get(1).getAsJsonObject().addProperty("successRate", (double) 0.96f);
        assertEquals(2, OrbRules.plan(orb, target, null, 20).boosts());

        assertNull(OrbRules.plan(orb("wrong-rank", 0, """
                {"type":"ENHANCE","rank":0,"targetSlots":["HEAD"]}
                """), target, null, 20));
        assertNull(OrbRules.plan(orb("wrong-slot", 0, """
                {"type":"ENHANCE","rank":1,"targetSlots":["CHEST"]}
                """), target, null, 20));
    }

    @Test
    public void failedEnhancementConsumesOneOrbAndAppliesTheConfiguredLevelLoss() throws Exception {
        var gear = gear();
        var definition = gear.getAsJsonObject("equipment").getAsJsonObject("enhance")
                .getAsJsonArray("levels").get(1).getAsJsonObject();
        definition.addProperty("successRate", 0);
        var equipment = instance(1, 1);
        var target = new Target(instance, gear, equipment, true);
        var orb = orb("raise", 0, """
                {"type":"ENHANCE","rank":1,"targetSlots":["HEAD"]}
                """);
        var plan = OrbRules.plan(orb, target, null, 0);
        var result = OrbRules.apply(plan, null, new Random(0));
        var view = inventory(equipment, List.of(entry("BAG", 1, "raise", "orb", 2)), List.of(), List.of());
        var updated = OrbPayments.apply(view, plan, null, result);

        assertFalse(result.enhancementSucceeded());
        assertEquals(1, OrbPayments.owned(updated, "raise"));
        assertEquals(0, OrbRules.number(updated.equipmentInstance(instance), "enhanceLevel"));
        assertEquals(95, OrbRules.number(updated.equipmentInstance(instance), "durabilityMax"));
        assertEquals(35, OrbRules.number(updated.equipmentInstance(instance), "durabilityValue"));
    }

    @Test
    public void repairPaysGoldSmallestFirstAndLeavesOtherCurrenciesAndHotbarAlone() throws Exception {
        var equipment = instance(0, 0);
        var target = new Target(instance, gear(), equipment, false);
        var orb = orb("repair", 120, """
                {"type":"REPAIR","repairAmount":80,"chargeSaleValue":true}
                """);
        var plan = OrbRules.plan(orb, target, null, 0);
        var change = OrbRules.apply(plan, null, new Random(0));
        var first = entry("BAG", 1, "repair", "orb", 2);
        var later = entry("BAG", 4, "repair", "orb", 1);
        var hotbar = entry("HOTBAR", 2, "repair", "orb", 2);
        var token = entry("CURRENCY", null, OrbRules.REMOTE_TOKEN, "currency", 1);
        var view = inventory(equipment, List.of(first, later), List.of(hotbar),
                List.of(entry("CURRENCY", null, "gold", "currency", 5),
                        entry("CURRENCY", null, "99a00003", "currency", 2), token));
        var updated = OrbPayments.apply(view, plan, null, change);

        assertEquals(100, OrbRules.number(updated.equipmentInstance(instance), "durabilityValue"));
        assertEquals(85, OrbPayments.gold(updated));
        assertEquals(8, count(updated, "99a00002"));
        assertEquals(5, count(updated, "99a00001"));
        assertEquals(token, updated.row(token.id()));
        assertEquals(first, updated.row(first.id()));
        assertNull(updated.row(later.id()));
        assertEquals(hotbar, updated.row(hotbar.id()));
        var broke = inventory(equipment, List.of(first), List.of(), List.of());
        assertEquals("P_5299", assertThrows(OrbPayments.Rejected.class,
                () -> OrbPayments.apply(broke, plan, null, change)).key());
        assertEquals(2, OrbPayments.owned(broke, "repair"));
        assertEquals(40, OrbRules.number(broke.equipmentInstance(instance), "durabilityValue"));
        var legacy = equipment.deepCopy();
        legacy.remove("durabilityValue");
        assertNull(OrbRules.plan(orb, new Target(instance, gear(), legacy, false), null, 0));
    }

    @Test
    public void transcendenceRechecksBothGoldAndMaterialsBeforeChangingRank() throws Exception {
        var equipment = instance(1, 0);
        var target = new Target(instance, gear(), equipment, false);
        var orb = orb("ascend", 20, """
                {"type":"TRANSCENDENCE","rank":0,"rankBasis":"CURRENT","chargeSaleValue":true}
                """);
        var plan = OrbRules.plan(orb, target, null, 0);
        assertEquals(50, plan.gold());
        assertEquals(Map.of("ore", 2L), plan.materials());
        var change = OrbRules.apply(plan, null, new Random(0));
        var funds = List.of(entry("CURRENCY", null, "99a00003", "currency", 1));
        var source = entry("BAG", 1, "ascend", "orb", 1);
        var missing = inventory(equipment, List.of(source), List.of(), funds);
        assertEquals("P_5291", assertThrows(OrbPayments.Rejected.class,
                () -> OrbPayments.apply(missing, plan, null, change)).key());

        var view = inventory(equipment, List.of(source, entry("BAG", 2, "ore", "material", 3)), List.of(), funds);
        var updated = OrbPayments.apply(view, plan, null, change);
        assertEquals(50, OrbPayments.gold(updated));
        assertEquals(0, OrbPayments.owned(updated, "ascend"));
        assertEquals(1, OrbPayments.owned(updated, "ore"));
        assertEquals(1, OrbRules.number(updated.equipmentInstance(instance), "transcendenceRank"));
    }

    @Test
    public void sharedEnchantDefinitionIsCachedAndFixedSlotsArePreserved() throws Exception {
        var fill = orb("enchant-fill", 0, """
                {"type":"ENCHANT","enchantOperation":"FILL_ONE_EMPTY","enchantMasterId":"enchant:basic"}
                """);
        var reroll = orb("enchant-reroll", 0, """
                {"type":"ENCHANT","enchantOperation":"REROLL_VALUE_RANDOM","enchantMasterId":"basic"}
                """);
        var read = new AtomicInteger();
        var definitions = masters(read, fill.master(), reroll.master());
        assertEquals(1, read.get());
        var original = instance(0, 0);
        original.add("enchants", JsonParser.parseString("""
                [{"enchantId":"locked","slotIndex":0,"effectId":"health","status":"MAX_HEALTH","type":"FLAT","value":3,"isLocked":true}]
                """));
        var target = new Target(instance, gear(), original, true);
        var change = OrbRules.apply(OrbRules.plan(fill, target, definitions, 0), null, new Random(0));
        var rows = change.equipment().getAsJsonArray("enchants");
        assertEquals(original.getAsJsonArray("enchants").get(0), rows.get(0));
        assertEquals("defense", rows.get(1).getAsJsonObject().get("effectId").getAsString());
        assertEquals(1, rows.get(1).getAsJsonObject().get("slotIndex").getAsInt());
        var filled = new Target(instance, gear(), change.equipment(), true);
        assertNull(OrbRules.plan(fill, filled, definitions, 0));
        var rerolled = OrbRules.apply(OrbRules.plan(reroll, filled, definitions, 0), null, new Random(0));
        assertEquals(rows.get(0), rerolled.equipment().getAsJsonArray("enchants").get(0));
        assertEquals("defense", rerolled.equipment().getAsJsonArray("enchants").get(1).getAsJsonObject()
                .get("effectId").getAsString());
        assertEquals(1, read.get());
    }

    @Test
    public void runeAttachmentAndRemovalConsumeOrbsAndReturnTheSameRuneToTheBag() throws Exception {
        var equip = instance(1, 0);
        var target = new Target(instance, gear(), equip, true);
        var rune = json("""
                {"id":"rune","category":"rune","maxStack":64,
                 "rune":{"targetSlots":["HEAD"],"targetTags":["leather"],"requiredEnhanceLevel":1}}
                """);
        var attach = orb("attach", 0, """
                {"type":"RUNE_ATTACH"}
                """);
        var detach = orb("detach", 0, """
                {"type":"RUNE_DETACH"}
                """);
        var pick = new RuneChoice("rune", null, rune);
        assertTrue(OrbRules.canAttach(target, rune));
        var plan = OrbRules.plan(attach, target, null, 0);
        var view = inventory(equip, List.of(entry("BAG", 1, "attach", "orb", 1),
                entry("BAG", 2, "rune", "rune", 1), entry("BAG", 3, "detach", "orb", 1)), List.of(), List.of());
        var equipped = OrbPayments.apply(view, plan, pick, OrbRules.apply(plan, pick, new Random(0)));
        assertEquals(0, OrbPayments.owned(equipped, "attach"));
        assertEquals(0, OrbPayments.owned(equipped, "rune"));
        var filled = new Target(instance, gear(), equipped.equipmentInstance(instance), true);
        assertEquals(1, filled.instance().getAsJsonArray("runes").size());

        var unpick = new RuneChoice("rune", 0, rune);
        var remove = OrbRules.plan(detach, filled, null, 0);
        var returned = OrbPayments.apply(equipped, remove, unpick, OrbRules.apply(remove, unpick, new Random(0)));
        assertEquals(0, OrbPayments.owned(returned, "detach"));
        assertEquals(1, OrbPayments.owned(returned, "rune"));
        assertEquals(0, returned.equipmentInstance(instance).getAsJsonArray("runes").size());
        assertEquals(Integer.valueOf(1), returned.container("BAG").rows().getFirst().slot());
    }

    private View inventory(JsonObject equipment, List<Entry> bag, List<Entry> hotbar, List<Entry> currency)
            throws IOException {
        var equipped = new Entry(UUID.randomUUID(), "EQUIP_SLOT", 2, "helmet", "equipment", instance,
                "EQUIPMENT", 1, null, VERSION);
        var containers = Map.of("BAG", container("BAG", bag), "HOTBAR", container("HOTBAR", hotbar),
                "CURRENCY", container("CURRENCY", currency), "EQUIP_SLOT", container("EQUIP_SLOT", List.of(equipped)));
        return new View(player, account, 1, 1, "class", id -> null, containers, Map.of(), Map.of(instance, "helmet"), 36)
                .withInstances(Map.of(instance, equipment));
    }

    private static Container container(String name, List<Entry> rows) {
        return new Container(UUID.randomUUID(), name, null, null, VERSION, rows);
    }

    private static Entry entry(String type, Integer slot, String id, String category, long quantity) {
        return new Entry(UUID.randomUUID(), type, slot, id, category, null, null, quantity, null, VERSION);
    }

    private JsonObject instance(int level, int rank) {
        return json("""
                {"equipmentInstanceId":"%s","accountId":"%s","itemId":"helmet","updatedAt":"%s",
                 "enhanceLevel":%d,"transcendenceRank":%d,"durabilityMax":100,"durabilityValue":40,
                 "runeMaxSlots":2,"statRolls":[],"enchants":[],"runes":[]}
                """.formatted(instance, account, VERSION, level, rank));
    }

    private static JsonObject gear() {
        return json("""
                {"id":"helmet","name":"Helmet","category":"equipment",
                 "equipment":{"slot":"HEAD","tag":"leather","rune":{},"enchant":{"maxSlots":2},
                   "enhance":{"maxLevel":1,"levels":[{"level":1,"durabilityBonus":5,"successRate":1},
                   {"level":2,"durabilityBonus":7,"successRate":0.98,"failAction":"DECREASE_ONE"}]},
                   "transcendence":[{"rank":1,"name":"Progressed","requiredEnhanceLevel":1,
                   "requiredCurrency":30,"requiredMaterials":[{"itemId":"item:ore","amount":2}],
                   "overrides":{"enhance":{"maxLevel":2}}}]}}
                """);
    }

    private static OrbRules.Orb orb(String id, int saleValue, String effect) {
        return OrbRules.from(json("""
                {"schemaVersion":1,"id":"%s","name":"%s","category":"orb","maxStack":64,
                 "saleValue":%d,"orb":{"effect":%s}}
                """.formatted(id, id, saleValue, effect)));
    }

    private static long count(View view, String id) {
        return view.container("CURRENCY").rows().stream().filter(row -> id.equals(row.itemId()))
                .mapToLong(Entry::quantity).sum();
    }

    private static MasterData.Snapshot masters(AtomicInteger reads, JsonObject... items) throws IOException {
        var seed = UUID.randomUUID();
        var itemRows = new JsonArray();
        for (var master : items) {
            var row = new JsonObject();
            row.add("master", master);
            itemRows.add(row);
        }
        return new MasterData(path -> {
            if (path.startsWith("Class/details") || path.startsWith("Skill/details"))
                return json("""
                        {"generation":"test","total":0,"items":[]}
                        """);
            if (path.startsWith("Item/details"))
                return json("""
                        {"generation":"test","total":%d,"items":%s}
                        """.formatted(itemRows.size(), itemRows));
            return switch (path) {
                case "master-data/health" -> json("""
                        {"lastSeedRunStatus":"SUCCEEDED","lastSeedRunId":"%s","lastSucceededAt":"%s"}
                        """.formatted(seed, VERSION));
                case "master-data/runtime-filebase" -> json("{\"schemaVersion\":1,\"files\":[]}");
                case "enchant/basic" -> {
                    reads.incrementAndGet();
                    yield json("""
                            {"schemaVersion":1,"id":"basic","targets":[{"equipmentType":"ARMOR","entries":[
                            {"effectId":"health","status":"MAX_HEALTH","type":"FLAT","value":"1~4","weight":1},
                            {"effectId":"defense","status":"DEFENSE","type":"FLAT","value":"2~6","weight":1}]}]}
                            """);
                }
                default -> throw new AssertionError("Unexpected master request " + path);
            };
        }).refresh();
    }

    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
}
