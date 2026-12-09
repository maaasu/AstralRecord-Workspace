package dev.astralrecord.server.feature.economy.loginbonus;

import dev.astralrecord.server.feature.inventory.persistence.InventoryRewardGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Paper の受取単位を保つ。日付も表示側と実際の付与側で同じ判定を使う。 */
public final class LoginBonusRewards {
    private static final ZoneId SERVER_DATE = ZoneId.of("Asia/Tokyo");
    private static final String GOLD = "99a00001";
    private static final String ASTRALD = "99a00008";
    public static final String FREYA_ORB = "40a00002";

    public record Reward(String id, int amount) {}
    public record Prepared(InventoryStore.View view, int storedFreya) {}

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
        var prepared = prepareWithDestination(baseline, date, level);
        return prepared == null ? null : prepared.view();
    }

    public static Prepared prepareWithDestination(InventoryStore.View baseline, LocalDate date, int level)
            throws IOException {
        var next = baseline;
        int storedFreya = 0;
        for (var reward : forDay(date, level)) {
            // 共通付与は通貨を財布へ、オーブ倉庫が使える場合は先に倉庫へ入れる。
            var placement = InventoryRewardGrant.addLoginBonus(next, reward.id(), reward.amount());
            if (placement.amount() != reward.amount()) return null;
            if (FREYA_ORB.equals(reward.id())
                    && !Objects.equals(next.container("STORAGE"), placement.view().container("STORAGE")))
                storedFreya = reward.amount();
            next = placement.view();
        }
        return new Prepared(next, storedFreya);
    }
}
