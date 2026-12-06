package dev.astralrecord.dev2.feature.loginbonus;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryRewardGrant;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Paper の受取単位を保つ。日付も表示側と実際の付与側で同じ判定を使う。 */
public final class LoginBonusRewards {
    private static final ZoneId SERVER_DATE = ZoneId.of("Asia/Tokyo");
    private static final String GOLD = "99a00001";
    private static final String ASTRALD = "99a00008";
    private static final String FREYA_ORB = "40a00002";

    public record Reward(String id, int amount) {}

    private LoginBonusRewards() {}

    public static LocalDate today(Clock clock) {
        return LocalDate.now(clock.withZone(SERVER_DATE));
    }

    public static List<Reward> forDay(LocalDate date, int accountLevel) {
        var rewards = new ArrayList<Reward>(3);
        rewards.add(new Reward(GOLD, 1_000));
        if (LoginBonusHoliday.isHolidayBonusDate(date)) rewards.add(new Reward(ASTRALD, 10));
        if (LoginBonusHoliday.isFridayBonusDate(date)) rewards.add(new Reward(FREYA_ORB, Math.max(1, accountLevel)));
        return List.copyOf(rewards);
    }

    public static InventoryStore.View prepare(InventoryStore.View baseline, LocalDate date, int level)
            throws IOException {
        var next = baseline;
        for (var reward : forDay(date, level)) {
            // 共通付与は通貨を財布へ、オーブ倉庫が使える場合は先に倉庫へ入れる。
            var placement = InventoryRewardGrant.addWithinUnlockedBag(next, reward.id(), reward.amount());
            if (placement.amount() != reward.amount()) return null;
            next = placement.view();
        }
        return next;
    }
}
