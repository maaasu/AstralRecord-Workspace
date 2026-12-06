package dev.astralrecord.dev2.feature.pet;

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
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStoreFixtures;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.EntityType;
import org.junit.BeforeClass;
import org.junit.Test;

public final class PetDataTest {
    @BeforeClass public static void registries() { MinecraftServer.init(); }

    @Test public void eggsDisregardPrivateDetailsAndOtherOwners() {
        UUID account = UUID.randomUUID(), eggId = UUID.randomUUID(), others = UUID.randomUUID();
        JsonObject egg = pet(eggId, account, true);
        JsonObject other = pet(others, UUID.randomUUID(), false);
        var data = PetData.Account.parse(master(), account, response(account, eggId, egg, other));

        assertEquals(Set.of(eggId), data.pets().keySet());
        assertTrue(data.selected().egg());
        assertEquals("", data.selected().name());
        assertEquals("", data.selected().sex());
        assertEquals(0, data.selected().level());
        assertFalse(data.selected().dead());
        assertEquals("犬の魔法の卵", data.selected().title(data.master()));
        assertThrows(IllegalArgumentException.class,
                () -> PetData.Account.parse(master(), UUID.randomUUID(), response(account, null, egg)));
    }

    @Test public void onlyMatchingBagAndGameEquipmentRowsCount() throws Exception {
        UUID player = UUID.randomUUID(), account = UUID.randomUUID(), adult = UUID.randomUUID(), egg = UUID.randomUUID();
        var data = PetData.Account.parse(master(), account, response(account, adult, pet(adult, account, false), pet(egg, account, true)));
        var bag = new Container(UUID.randomUUID(), "BAG", 36, null, "v1",
                List.of(row("BAG", 1, egg, "81a00001", "PET_EGG"), row("BAG", 2, adult, "other", "PET")));
        var locked = new Container(UUID.randomUUID(), "EQUIP_SLOT", 7, null, "v1",
                List.of(row("EQUIP_SLOT", 7, egg, "81a00001", "PET_EGG")));
        var equipped = new Container(UUID.randomUUID(), "EQUIP_SLOT", 7, null, "v2",
                List.of(row("EQUIP_SLOT", 7, adult, "80a00001", "PET")));
        var base = InventoryStoreFixtures.movement(player, account);
        var wrong = base.withContainers(Map.of("BAG", bag, "EQUIP_SLOT", locked));
        var right = base.withContainers(Map.of("BAG", bag, "EQUIP_SLOT", equipped));

        assertEquals(List.of(egg), data.bag(wrong).stream().map(PetData.Pet::id).toList());
        assertNull(data.bagRow(wrong, data.selected()));
        assertNull(data.equipped(wrong));
        assertNotNull(data.equipped(right));
        assertEquals(adult, data.equipped(right).id());
        assertEquals(0.7, data.master().size(data.equipped(right)), 1.0e-6);
    }

    @Test public void materialReferencesAndImmutableOperationMatchSharedApi() {
        var master = master();
        assertEquals(EntityType.WOLF, master.species().get("wolf").entityType());
        assertEquals("40a00020", master.reviveOrbItemId());
        assertEquals(List.of(new PetData.Cost("10a00084", 3)), master.species().get("wolf").hatchMaterials());

        var id = UUID.randomUUID();
        var body = new JsonObject();
        body.addProperty("operationId", id.toString());
        var operation = new PetFeature.Mutation(UUID.randomUUID(), id, "PUT", "/equipped", body, true, Set.of());
        body.addProperty("name", "unrelated");
        operation.body().remove("operationId");
        assertEquals(id.toString(), operation.body().get("operationId").getAsString());
        assertFalse(operation.body().has("name"));
    }

    @Test public void basicAttackUsesSpeciesMasterAndRejectsDisabledOrNonpositiveAttacks() {
        var master = PetData.Master.parse(JsonParser.parseString("""
                {"rules":{"autonomousAttackRange":8},"species":[
                    {"id":"wolf","entityType":"WOLF","basicAttack":{"damageRatio":0.35,"cooldownSeconds":3,"range":3}},
                    {"id":"cat","entityType":"CAT","basicAttack":{"damageRatio":0.25,"cooldownSeconds":4,"range":3}},
                    {"id":"chicken","entityType":"CHICKEN","basicAttack":{"damageRatio":0.1,"cooldownSeconds":5,"range":3}},
                    {"id":"none","entityType":"PIG"},
                    {"id":"broken","entityType":"SHEEP","basicAttack":{"damageRatio":0.2,"cooldownSeconds":-5,"range":3}}
                ]}
                """).getAsJsonObject());
        assertEquals(new PetData.BasicAttack(.35, 3000, 3), master.species().get("wolf").basicAttack());
        assertEquals(new PetData.BasicAttack(.25, 4000, 3), master.species().get("cat").basicAttack());
        assertEquals(new PetData.BasicAttack(.1, 5000, 3), master.species().get("chicken").basicAttack());
        assertNull(master.species().get("none").basicAttack());
        assertNull(master.species().get("broken").basicAttack());
        assertEquals(8, master.autonomousAttackRange(), .001);
    }

    @Test public void powerUsesTheStrongestScaledOwnerAttackAndOnlyAdultInstanceStats() {
        var species = PetData.Master.parse(JsonParser.parseString("""
                {"species":[{"id":"wolf","entityType":"WOLF",
                 "stats":{"POWER":{"inheritanceMin":0.1,"inheritanceMax":0.5,"scale":20}}}]}
                """).getAsJsonObject()).species().get("wolf");
        var stats = Map.of("ATTACK", 50d, "MELEE_ATTACK", 20d, "RANGED_ATTACK", 30d, "DEXTERITY", 50d,
                "MAGIC_ATTACK", 80d, "INTELLIGENCE", 20d);
        assertEquals(46.8d, PetAttackPower.inherited(key -> stats.getOrDefault(key, 0d), species.power(), 20), .0001);
        assertEquals(15.6d, PetAttackPower.inherited(key -> stats.getOrDefault(key, 0d), species.power(), -5), .0001);

        var owner = UUID.randomUUID();
        var adultId = UUID.randomUUID();
        var eggId = UUID.randomUUID();
        var adult = pet(adultId, owner, false);
        var egg = pet(eggId, owner, true);
        var power = JsonParser.parseString("{\"POWER\":{\"currentValue\":20}}");
        adult.getAsJsonObject("details").add("stats", power);
        egg.getAsJsonObject("details").add("stats", power);
        var account = PetData.Account.parse(master(), owner, response(owner, adultId, adult, egg));
        assertEquals(20d, account.pets().get(adultId).currentPower(), .001);
        assertEquals(0d, account.pets().get(eggId).currentPower(), .001);
    }

    @Test public void growthDetailsUseSavedAdultExperienceButNeverEggDetails() {
        var owner = UUID.randomUUID();
        var adultId = UUID.randomUUID();
        var eggId = UUID.randomUUID();
        var adult = pet(adultId, owner, false);
        var egg = pet(eggId, owner, true);
        for (var row : List.of(adult, egg)) {
            row.getAsJsonObject("details").addProperty("level", 5);
            row.getAsJsonObject("details").addProperty("experience", 2280);
        }
        var rules = PetData.Master.parse(JsonParser.parseString("""
                {"experience":{"wave":[0,90,35,140,60,185,95,230]}}
                """).getAsJsonObject());
        var data = PetData.Account.parse(rules, owner, response(owner, adultId, adult, egg));
        var progress = data.master().experience().progress(data.selected().level(), data.selected().experience(), data.master().maxLevel());
        assertNotNull(progress);
        assertEquals(2280, progress.current());
        assertEquals(4560, progress.required());
        assertEquals(0, data.pets().get(eggId).experience());
    }

    private static PetData.Master master() {
        return PetData.Master.parse(JsonParser.parseString("""
                {"rules":{"facilityId":"pet_center","reviveOrbItemId":"item:40a00020","maxLevel":100,
                          "breedMinLevel":20,"sizeGrowth":{"initialScale":0.5,"matureScale":1,"matureLevel":20}},
                 "species":[{"id":"wolf","displayName":"犬","entityType":"WOLF",
                             "hatchMaterials":[{"itemId":"item:10a00084","quantity":3}]}]}
                """).getAsJsonObject());
    }

    private static JsonObject pet(UUID id, UUID account, boolean egg) {
        JsonObject pet = JsonParser.parseString("""
                {"speciesId":"wolf","version":1,
                 "details":{"name":"コハク","sex":"MALE","level":1,"size":1.4,"healthRatio":0.75}}
                """).getAsJsonObject();
        pet.addProperty("instanceId", id.toString());
        pet.addProperty("accountId", account.toString());
        pet.addProperty("itemId", egg ? "81a00001" : "80a00001");
        pet.addProperty("isEgg", egg);
        return pet;
    }

    private static JsonObject response(UUID account, UUID selected, JsonObject... pets) {
        var data = new JsonObject();
        data.addProperty("accountId", account.toString());
        if (selected != null) data.addProperty("equippedPetId", selected.toString());
        var instances = new JsonArray();
        for (var pet : pets) instances.add(pet);
        data.add("instances", instances);
        return data;
    }

    private static Entry row(String container, int slot, UUID instance, String item, String instanceType) {
        return new Entry(UUID.randomUUID(), container, slot, item, item.startsWith("81") ? "pet_egg" : "pet",
                instance, instanceType, 1, null, "v1");
    }
}
