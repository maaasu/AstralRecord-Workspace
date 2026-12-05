package dev.astralrecord.dev2.feature.sell;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.InvalidMove;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/** 選択した所持行の売却価格を計算し、消費とゴールドの付与をまとめる。 */
public final class SellSettlement {
    public record Total(long quantity, long gold) {}

    public static final class Rejected extends IOException {
        private static final long serialVersionUID = 1L;
        private final String key;

        Rejected(String key) {
            super(key);
            this.key = key;
        }

        public String key() { return key; }
    }

    private SellSettlement() {}

    public static String refusal(View inventory, Entry entry, JsonObject master) {
        if (entry == null || master == null || flag(master, "unSellable") || entry.slot() == null
                || entry.slot() < 1 || entry.quantity() <= 0 || !ordinarySlot(entry)) return "P_5605";
        if ("EQUIPMENT".equals(entry.instanceType())) {
            JsonObject gear = inventory.equipmentInstance(entry.instanceId());
            if (gear == null || flag(gear, "isProtected")
                    || gear.get("nexusRegisteredBooks") instanceof JsonArray registrations && !registrations.isEmpty())
                return "P_5680";
        }
        return null;
    }

    public static Total total(View inventory, MasterData.Snapshot masters, Map<UUID, Long> selected)
            throws IOException {
        long quantity = 0;
        long gold = 0;
        try {
            for (var selection : selected.entrySet()) {
                var entry = inventory.row(selection.getKey());
                var master = entry == null || entry.itemId() == null ? null : masters.item(entry.itemId());
                var refusal = refusal(inventory, entry, master);
                if (refusal != null) throw new Rejected(refusal);
                long amount = selection.getValue();
                if (amount < 1 || amount > entry.quantity() || entry.instanceId() != null && amount != entry.quantity())
                    throw new InvalidMove("売却対象の数量が変わりました");
                var value = master.get("saleValue");
                long price = value == null || value.isJsonNull() ? 0 : Math.max(0, value.getAsLong());
                gold = Math.addExact(gold, Math.multiplyExact(price, amount));
                quantity = Math.addExact(quantity, amount);
            }
            return new Total(quantity, gold);
        } catch (ArithmeticException invalid) {
            throw new IOException("売却数量または金額が上限を超えています", invalid);
        }
    }

    public static View sell(View inventory, MasterData.Snapshot masters, Map<UUID, Long> selected, UUID operation)
            throws IOException {
        var total = total(inventory, masters, selected);
        var after = InventoryStore.discard(inventory, selected);
        return total.gold() == 0 ? after : GoldCurrency.change(after, total.gold(), operation);
    }

    private static boolean ordinarySlot(Entry entry) {
        return "BAG".equals(entry.container()) || "HOTBAR".equals(entry.container()) && entry.slot() <= 9;
    }

    private static boolean flag(JsonObject source, String key) {
        var value = source.get(key);
        return value != null && !value.isJsonNull() && value.getAsBoolean();
    }
}
