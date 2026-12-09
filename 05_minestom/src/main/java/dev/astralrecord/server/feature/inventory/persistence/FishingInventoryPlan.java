package dev.astralrecord.server.feature.inventory.persistence;

import dev.astralrecord.server.feature.life.fishing.service.FishingCatalog;
import dev.astralrecord.server.feature.life.fishing.service.FishingCatch;
import dev.astralrecord.server.feature.life.fishing.service.FishingSession;
import java.io.IOException;
import java.util.UUID;

/** 保存を行わず、釣った時点のマスターとバッグの共通ルールで付与の変更だけを作る。 */
public final class FishingInventoryPlan {
    private FishingInventoryPlan() {}

    public record Plan(UUID operation, UUID lease, String item, InventoryStore.View baseline, InventoryStore.View working,
                       long accepted, long discarded, int remainingBagSlots, boolean consumedBagSlot) {}

    public static Plan create(InventoryStore.View view, FishingSession.Catch caught) throws IOException {
        return create(view, FishingCatch.capture(caught));
    }

    public static Plan create(InventoryStore.View view, FishingCatch.CatchProof caught) throws IOException {
        var identity = caught.identity();
        if (!view.player.equals(identity.player()) || !view.account.equals(identity.character()))
            throw new IOException("釣果の保存先が一致しません");
        String item = caught.item();
        long requested = caught.amount();
        var model = caught.itemDefinition();
        String category;
        try {
            category = FishingCatalog.rewardCategory(model, item);
            if (requested <= 0) throw new IllegalArgumentException("Invalid caught amount");
        } catch (IllegalArgumentException invalid) {
            throw new IOException("釣果アイテムの定義が不正です", invalid);
        }
        int before = InventoryItemGrant.freeBagSlots(view);
        // 確定済み操作 ID を使用し、同じ入力からは同じ行 ID を計画する。
        var grant = InventoryItemGrant.addToBag(view, model, item, category, requested, caught.operation());
        int after = InventoryItemGrant.freeBagSlots(grant.view());
        return new Plan(caught.operation(), identity.lease(), item, view, grant.view(), grant.amount(), requested - grant.amount(),
                after, after < before);
    }
}
