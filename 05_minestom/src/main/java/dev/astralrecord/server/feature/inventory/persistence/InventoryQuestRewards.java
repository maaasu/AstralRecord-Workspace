package dev.astralrecord.server.feature.inventory.persistence;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.*;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import dev.astralrecord.server.feature.quest.service.QuestCatalog;
import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import dev.astralrecord.server.feature.quest.service.QuestRewardProgress;
import dev.astralrecord.server.feature.quest.service.QuestService.RewardUnavailable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 保存前の所持欄に、定義済みの報酬を全量配置できるか調べる。 */
public final class InventoryQuestRewards {
    private static final List<String> GOLD_IDS = List.of(
            "99a00001", "99a00002", "99a00003", "99a00004", "99a00005", "99a00006", "99a00007");
    private static final String EXP_POINT_ITEM = "99a00017";
    private static final String REBIRTH_ORB = "40a00006";

    private InventoryQuestRewards() {}

    public static View plan(View baseline, QuestCatalog.Quest quest, QuestRewardProgress progress, UUID operation)
            throws IOException {
        var result = planGold(baseline, quest.gold(), operation);
        if (progress != null && progress.expPoints() > 0)
            result = add(result, EXP_POINT_ITEM, progress.expPoints(), operation);
        for (var item : quest.rewards())
            result = add(result, item.id(), item.amount(), operation);
        if (progress != null && progress.rebirthCompleted())
            result = add(result, REBIRTH_ORB, 1, operation);
        return result;
    }

    public record DefeatLoot(View view, List<ChallengeLoot.Reward> received, boolean bagFull) {}

    /** 討伐時点で入る品だけを、ゴールド・進行と同じ保存に含める。 */
    public static DefeatLoot planDefeat(View baseline, QuestRewardProgress progress, UUID operation,
                                        long gold, List<ChallengeLoot.Reward> drops) throws IOException {
        var view = planGold(baseline, gold, operation);
        if (progress != null && progress.expPoints() > 0)
            view = add(view, EXP_POINT_ITEM, progress.expPoints(), operation);
        boolean bagFull = false;
        if (progress != null && progress.rebirthCompleted()) {
            var orb = InventoryRewardGrant.add(view, REBIRTH_ORB, 1);
            view = orb.view();
            bagFull = orb.amount() < 1;
        }
        var loot = fitDrops(view, drops);
        return bagFull ? new DefeatLoot(loot.view(), loot.received(), true) : loot;
    }

    public static DefeatLoot fitDrops(View view, List<ChallengeLoot.Reward> drops) {
        boolean bagFull = false;
        var received = new ArrayList<ChallengeLoot.Reward>();
        for (var drop : drops) {
            InventoryItemGrant.Result placed;
            try {
                placed = InventoryRewardGrant.add(view, drop.itemId(), drop.amount());
            } catch (IOException invalid) {
                System.getLogger(InventoryQuestRewards.class.getName()).log(System.Logger.Level.WARNING,
                        "討伐ドロップの品を付与できません　" + drop.itemId(), invalid);
                continue;
            }
            view = placed.view();
            if (placed.amount() > 0)
                received.add(new ChallengeLoot.Reward(drop.itemId(), placed.amount(), drop.rate()));
            if (placed.amount() < drop.amount()) bagFull = true;
        }
        return new DefeatLoot(view, List.copyOf(received), bagFull);
    }

    /** 採集完了時点でバッグに入る品だけを、ゴールド・進行・ツール耐久消費と同じ保存に含める。 */
    public static DefeatLoot planGatheringDrops(View baseline, QuestRewardProgress progress, UUID operation,
                                                long gold, List<ChallengeLoot.Reward> drops,
                                                UUID capturedTool, boolean wearTool) throws IOException {
        var loot = planDefeat(baseline, progress, operation, gold, drops);
        var worn = InventoryStore.wearGatheringTool(loot.view(), capturedTool, wearTool);
        return new DefeatLoot(worn, loot.received(), loot.bagFull());
    }

    /** Frozen gathering loot; if any item cannot fit, no inventory delta is committed. */
    public static View planGathering(View baseline, List<ChallengeLoot.Reward> drops, long money,
                                     QuestRewardProgress progress, UUID operation, UUID capturedTool,
                                     boolean wearTool) throws IOException {
        var result = planProgress(planGold(baseline, money, operation), progress, operation);
        for (var item : drops) result = add(result, item.itemId(), item.amount(), operation);
        return InventoryStore.wearGatheringTool(result, capturedTool, wearTool);
    }

    /** 討伐経験値から発生した転生報酬も同じ所持欄に配置する。 */
    public static View planProgress(View baseline, QuestRewardProgress progress, UUID operation) throws IOException {
        var result = baseline;
        if (progress != null && progress.expPoints() > 0)
            result = add(result, EXP_POINT_ITEM, progress.expPoints(), operation);
        if (progress != null && progress.rebirthCompleted())
            result = add(result, REBIRTH_ORB, 1, operation);
        return result;
    }

    /** Paper の管理EXPでも転生報酬のオーブは所持倉庫を優先する。 */
    public static View planAdministrativeExperience(View baseline, QuestRewardProgress progress, UUID operation)
            throws IOException {
        var working = baseline;
        if (progress.expPoints() > 0) working = add(working, EXP_POINT_ITEM, progress.expPoints(), operation);
        if (!progress.rebirthCompleted()) return working;
        var orb = InventoryRewardGrant.addLoginBonus(working, REBIRTH_ORB, 1);
        if (orb.amount() != 1) throw new RewardUnavailable("reward_no_space");
        return orb.view();
    }

    public static View planGold(View baseline, long gold, UUID operation) throws IOException {
        var result = baseline;
        long denomination = 1_000_000;
        for (int index = GOLD_IDS.size() - 1; index >= 0 && gold > 0; index--, denomination /= 10) {
            long units = gold / denomination;
            if (units > 0) result = add(result, GOLD_IDS.get(index), units, operation);
            gold %= denomination;
        }
        return result;
    }

    private static View add(View view, String item, long amount, UUID operation) throws IOException {
        var definition = view.master.apply(item);
        if (definition == null) throw new RewardUnavailable("reward_pending");
        String category = text(definition, "category");
        if (category == null || definition.get("equipment") instanceof JsonObject)
            throw new RewardUnavailable("reward_pending");
        category = category.toLowerCase(Locale.ROOT);
        if ("equipment".equals(category) || "pet".equals(category) || "pet_egg".equals(category))
            throw new RewardUnavailable("reward_pending");

        boolean currency = category.equals("currency");
        if (currency) {
            Container container = InventoryItemGrant.container(view, "CURRENCY");
            if (!container.enabled()) throw new RewardUnavailable("reward_pending");
            return addCurrency(view, container, new ArrayList<>(container.rows()), item, category, amount, operation);
        }
        if ("orb".equals(category)) {
            var stored = StorageService.storeAcquiredOrb(view, item, amount, operation);
            if (stored != view) return stored;
        }
        Container container = InventoryItemGrant.container(view, "BAG");
        if (!container.enabled()) throw new RewardUnavailable("reward_pending");

        var placed = InventoryItemGrant.addToBag(view, definition, item, category, amount, operation);
        if (placed.amount() != amount) throw new RewardUnavailable("reward_no_space");
        return placed.view();
    }

    private static View addCurrency(View view, Container holder, List<Entry> rows, String item,
                                    String category, long amount, UUID operation) throws IOException {
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            if (!InventoryItemGrant.stackOf(row, item, category)) continue;
            if (amount > Long.MAX_VALUE - row.quantity()) throw new RewardUnavailable("reward_no_space");
            rows.set(index, row.withQuantity(row.quantity() + amount));
            return view.withContainers(Map.of(holder.type(), holder.withRows(rows)));
        }
        rows.add(newRow(holder.type(), null, item, category, amount, operation));
        return view.withContainers(Map.of(holder.type(), holder.withRows(rows)));
    }

    private static Entry newRow(String type, Integer slot, String item, String category, long amount, UUID operation) {
        UUID id = stable(operation + ":" + type + ":" + slot + ":" + item);
        return new Entry(id, type, slot, item, category, null, null, amount, null, null);
    }

    private static UUID stable(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}
