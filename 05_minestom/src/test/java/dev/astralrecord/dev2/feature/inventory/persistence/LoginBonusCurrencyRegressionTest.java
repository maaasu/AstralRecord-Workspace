package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.loginbonus.LoginBonusRewards;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class LoginBonusCurrencyRegressionTest {
    @Test public void standardAndHolidayRewardsDoNotNeedBuiltInCurrencyInPublishedItemMaster() throws Exception {
        var player = UUID.randomUUID();
        var account = UUID.randomUUID();
        var baseline = new InventoryStore.View(player, account, 1, 1, "adventurer",
                ignored -> null, Map.of(), Map.of(), Map.of(), 36);
        var regular = LoginBonusRewards.prepare(baseline, LocalDate.of(2026, 12, 7), 1);
        assertNotNull(regular);
        assertEquals(1_000, GoldCurrency.balance(regular));
        var holiday = LoginBonusRewards.prepare(baseline, LocalDate.of(2026, 12, 6), 1);
        assertNotNull(holiday);
        assertEquals(1_000, GoldCurrency.balance(holiday));
        assertEquals(10, holiday.container("CURRENCY").rows().stream()
                .filter(row -> row.itemId().equals("99a00008")).mapToLong(InventoryStore.Entry::quantity).sum());
        assertNull(baseline.container("CURRENCY"));
    }

    @Test public void fridayRewardMergesIntoAnExistingStorageStackWithoutRemoteToken() throws Exception {
        String orb = "40a00002";
        var model = new com.google.gson.JsonObject();
        model.addProperty("id", orb);
        model.addProperty("category", "orb");
        model.addProperty("maxStack", 64);
        var storedOrb = new InventoryStore.Entry(UUID.randomUUID(), "STORAGE", 1, orb, "orb",
                null, null, 20, null, null, null);
        var storage = new InventoryStore.Container(UUID.randomUUID(), "STORAGE", 225, null, null, java.util.List.of(storedOrb));
        var baseline = new InventoryStore.View(UUID.randomUUID(), UUID.randomUUID(), 4, 1, "adventurer",
                id -> orb.equals(id) ? model : null, Map.of("STORAGE", storage), Map.of(), Map.of(), 0);
        var date = LocalDate.of(2026, 12, 4);
        var prepared = LoginBonusRewards.prepareWithDestination(baseline, date, 4);
        assertNotNull("既存の倉庫スタックへ入るのでバッグの空きは不要", prepared);
        assertEquals(4, prepared.storedFreya());
        var claim = prepared.view();
        assertEquals(24, claim.container("STORAGE").rows().getFirst().quantity());
        assertEquals(20, baseline.container("STORAGE").rows().getFirst().quantity());
        assertEquals(1_000, GoldCurrency.balance(claim));

        var noMatch = new InventoryStore.View(UUID.randomUUID(), UUID.randomUUID(), 4, 1, "adventurer",
                id -> orb.equals(id) ? model : null, Map.of(), Map.of(), Map.of(), 0);
        assertNull("該当の倉庫スタックもバッグの空きもなければ未受領",
                LoginBonusRewards.prepare(noMatch, LocalDate.of(2026, 12, 4), 4));
        assertEquals(0, GoldCurrency.balance(noMatch));
    }
    @Test public void bagDeliveryAndOrdinaryClaimDoNotRequestTheStorageNotice() throws Exception {
        String orb = "40a00002";
        var model = new com.google.gson.JsonObject();
        model.addProperty("id", orb);
        model.addProperty("category", "orb");
        model.addProperty("maxStack", 64);
        var bag = new InventoryStore.Container(UUID.randomUUID(), "BAG", 36, null, null, java.util.List.of());
        var initial = new InventoryStore.View(UUID.randomUUID(), UUID.randomUUID(), 1, 1, "adventurer",
                id -> orb.equals(id) ? model : null, Map.of("BAG", bag), Map.of(), Map.of(), 36);
        var friday = LoginBonusRewards.prepareWithDestination(initial, LocalDate.of(2026, 12, 4), 1);
        assertNotNull(friday);
        assertEquals(0, friday.storedFreya());
        assertEquals(orb, friday.view().container("BAG").rows().getFirst().itemId());
        var monday = LoginBonusRewards.prepareWithDestination(initial, LocalDate.of(2026, 12, 7), 1);
        assertNotNull(monday);
        assertEquals(0, monday.storedFreya());
    }
}
