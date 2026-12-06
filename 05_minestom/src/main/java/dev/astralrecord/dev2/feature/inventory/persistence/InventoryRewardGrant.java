package dev.astralrecord.dev2.feature.inventory.persistence;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.feature.item.AdminItemCatalog;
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

    private static InventoryItemGrant.Result add(View view, String itemId, int amount, boolean respectBagCapacity)
            throws IOException {
        var currency = AdminItemCatalog.builtInCurrencyId(itemId);
        if (currency != null) {
            return InventoryItemGrant.currency(view, currency, Math.max(0, amount));
        }
        var definition = view.master.apply(itemId);
        if (definition == null) throw new IOException("報酬アイテムの定義を確認できません");
        return InventoryItemGrant.grant(view, definition, amount, respectBagCapacity);
    }
}
