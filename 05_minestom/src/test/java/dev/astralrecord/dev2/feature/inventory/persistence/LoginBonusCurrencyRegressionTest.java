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
}
