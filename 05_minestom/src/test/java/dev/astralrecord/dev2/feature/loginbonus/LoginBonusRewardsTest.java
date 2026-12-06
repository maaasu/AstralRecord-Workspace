package dev.astralrecord.dev2.feature.loginbonus;

import static org.junit.Assert.assertEquals;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.Test;

public class LoginBonusRewardsTest {
    @Test public void dayChangesAtMidnightInJapan() {
        assertEquals(LocalDate.of(2026, 12, 6), LoginBonusRewards.today(clock("2026-12-06T14:59:59Z")));
        assertEquals(LocalDate.of(2026, 12, 7), LoginBonusRewards.today(clock("2026-12-06T15:00:00Z")));
    }

    @Test public void regularFridayHolidayAndOverlappingBonusesMatchPaper() {
        var gold = new LoginBonusRewards.Reward("99a00001", 1_000);
        var astrald = new LoginBonusRewards.Reward("99a00008", 10);
        assertEquals(List.of(gold), LoginBonusRewards.forDay(LocalDate.of(2026, 12, 7), 4));
        assertEquals(List.of(gold, new LoginBonusRewards.Reward("40a00002", 4)),
                LoginBonusRewards.forDay(LocalDate.of(2026, 12, 4), 4));
        assertEquals(List.of(gold, astrald), LoginBonusRewards.forDay(LocalDate.of(2026, 12, 6), 4));
        assertEquals(List.of(gold, astrald, new LoginBonusRewards.Reward("40a00002", 1)),
                LoginBonusRewards.forDay(LocalDate.of(2027, 1, 1), 0));
    }

    private static Clock clock(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }
}
