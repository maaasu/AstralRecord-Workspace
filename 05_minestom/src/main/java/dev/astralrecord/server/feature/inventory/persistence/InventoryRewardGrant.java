package dev.astralrecord.server.feature.inventory.persistence;

import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.inventory.item.AdminItemCatalog;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import java.io.IOException;

/** 挑戦マスターが参照するアイテムを、現在の所持品マスターで付与する。 */
public final class InventoryRewardGrant {
    private InventoryRewardGrant() {}

    public static InventoryItemGrant.Result add(View view, String itemId, int amount) throws IOException {
        return add(view, itemId, amount, true);
    }

    /** メールのバッグ配置は解放枠数を上限にする。 */
    public static InventoryItemGrant.Result addWithinUnlockedBag(View view, String itemId, int amount) throws IOException {
        return add(view, itemId, amount, false);
    }

    /** ログイン報酬は旧版どおり、既存のオーブ収納をバッグより先に確認する。 */
    public static InventoryItemGrant.Result addLoginBonus(View view, String itemId, int amount) throws IOException {
        if (AdminItemCatalog.builtInCurrencyId(itemId) == null) {
            var item = view.master.apply(itemId);
            if (item != null && item.has("category") && item.get("category").isJsonPrimitive()
                    && "orb".equalsIgnoreCase(item.get("category").getAsString())) {
                var stored = StorageService.mergeRewardOrbIntoExistingStack(view, itemId, amount);
                if (stored != view) return new InventoryItemGrant.Result(stored, amount);
            }
        }
        return addWithinUnlockedBag(view, itemId, amount);
    }

    private static InventoryItemGrant.Result add(View view, String itemId, int amount, boolean respectBagCapacity)
            throws IOException {
        var currency = AdminItemCatalog.builtInCurrencyId(itemId);
        if (currency != null) {
            return InventoryItemGrant.currency(view, currency, Math.max(0, amount));
        }
        var definition = view.master.apply(itemId);
        if (definition == null) throw new IOException("報酬アイテムの定義を確認できません");
        return InventoryItemGrant.grant(view, definition, amount, respectBagCapacity, null);
    }
}
