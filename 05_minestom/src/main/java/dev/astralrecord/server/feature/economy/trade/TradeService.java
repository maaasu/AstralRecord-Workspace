package dev.astralrecord.server.feature.economy.trade;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 予約内容を版付き所持品と照合し、既存の取引 API で送信する。 */
public final class TradeService {
    private static final String COMMIT_PATH = "/api/trade/commit";
    private final AstralApi api;

    public enum ItemDenial {
        UNAVAILABLE("P_6204"),
        PROTECTED("P_5680");

        private final String key;

        ItemDenial(String key) { this.key = key; }

        public String key() { return key; }
    }

    public static final class Refused extends IOException {
        private final String key;

        public Refused(String key) {
            super(key);
            this.key = key;
        }

        public String key() { return key; }
    }

    public record Item(Entry entry, long quantity) {}

    public record Offer(List<Item> items, long gold) {
        public Offer { items = List.copyOf(items); }
    }

    public TradeService(AstralApi api) {
        this.api = api;
    }

    public static ItemDenial itemDenial(View view, Entry entry, MasterData.Snapshot definitions) {
        if (entry == null || entry.quantity() < 1
                || !("BAG".equals(entry.container()) || "HOTBAR".equals(entry.container())))
            return ItemDenial.UNAVAILABLE;
        if ("HOTBAR".equals(entry.container()) && (entry.slot() == null || entry.slot() < 1 || entry.slot() > 9))
            return ItemDenial.UNAVAILABLE;
        JsonObject master = entry.itemId() == null ? null : definitions.item(entry.itemId());
        if (master == null || flag(master, "unTradeable")) return ItemDenial.UNAVAILABLE;
        if ("STELLA_ITEM".equalsIgnoreCase(entry.instanceType())) {
            return ItemDenial.UNAVAILABLE;
        }
        if ("EQUIPMENT".equals(entry.instanceType())) {
            UUID instanceId = entry.instanceId();
            var gear = instanceId == null ? null : view.equipmentInstance(instanceId);
            if (gear == null) return ItemDenial.UNAVAILABLE;
            if (view.equipped().stream().anyMatch(equipped -> instanceId.equals(equipped.instanceId())))
                return ItemDenial.UNAVAILABLE;
            if (flag(gear, "isProtected")
                    || gear.get("nexusRegisteredBooks") instanceof JsonArray books && !books.isEmpty())
                return ItemDenial.PROTECTED;
        }
        return null;
    }

    private static boolean flag(JsonObject row, String key) {
        return row.get(key) instanceof JsonPrimitive value && value.getAsBoolean();
    }

    /** 検証に使用した所持品と予約内容は、同じ操作 ID の再送でも変わらない。 */
    public Offer send(View sender, View receiver, UUID operation, Offer offer, MasterData.Snapshot definitions)
            throws IOException {
        if (sender.accountId().equals(receiver.accountId()))
            throw new Refused("P_6203");
        if (offer.gold() < 0 || offer.gold() > GoldCurrency.balance(sender))
            throw new Refused("P_6203");
        if (offer.gold() == 0 && offer.items().isEmpty())
            throw new Refused("P_6202");
        for (Item line : offer.items()) {
            Entry expected = line.entry();
            Entry source = sender.row(expected.id());
            ItemDenial denial = itemDenial(sender, source, definitions);
            if (denial != null) throw new Refused(denial.key());
            if (!Objects.equals(source.itemId(), expected.itemId())
                    || !Objects.equals(source.instanceId(), expected.instanceId())
                    || !Objects.equals(source.instanceType(), expected.instanceType())
                    || line.quantity() < 1 || line.quantity() > source.quantity()
                    || source.instanceId() != null && line.quantity() != 1)
                throw new Refused("P_6204");
        }
        var response = api.commercePost(COMMIT_PATH, request(sender.accountId(), receiver.accountId(), operation, offer));
        if (!(response.get("operationId") instanceof JsonPrimitive id) || !id.isString()
                || !operation.toString().equalsIgnoreCase(id.getAsString()))
            throw new AstralApi.CommerceUncertain("取引の確定応答を照合できません");
        return offer;
    }

    private static JsonObject request(UUID sender, UUID receiver, UUID operation, Offer offer) {
        var body = new JsonObject();
        body.addProperty("operationId", operation.toString());
        body.addProperty("playerAAccountId", sender.toString());
        body.addProperty("playerBAccountId", receiver.toString());
        var items = new JsonArray();
        for (Item line : offer.items()) {
            var item = new JsonObject();
            item.addProperty("sourceInventoryEntryId", line.entry().id().toString());
            item.addProperty("quantity", line.quantity());
            items.add(item);
        }
        body.add("playerAItems", items);
        body.add("playerBItems", new JsonArray());
        body.addProperty("playerAGold", offer.gold());
        body.addProperty("playerBGold", 0);
        body.addProperty("updatedBy", sender.toString());
        return body;
    }

    public static String failureKey(Exception failure) {
        if (failure instanceof Refused refused) return refused.key();
        if (failure instanceof AstralApi.CommerceUncertain) return "trade_pending";
        if (failure instanceof AstralApi.CommerceRejected rejected) {
            String code = rejected.code();
            if ("trade.instance_protected".equals(code)) return "P_5680";
            if ("trade.insufficient_gold".equals(code) || "trade.gold_overflow".equals(code))
                return "P_6203";
            if ("trade.source_entry_unavailable".equals(code) || "trade.source_quantity_changed".equals(code))
                return "P_6204";
        }
        return "P_6209";
    }
}
