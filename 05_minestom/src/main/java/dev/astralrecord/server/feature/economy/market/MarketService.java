package dev.astralrecord.server.feature.economy.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** 共有 API が管理する出品、決済、再送結果の読み書き。 */
public final class MarketService {
    public static final int PAGE_SIZE = 36;
    private static final String BASE = "market/";
    private final AstralApi api;

    public MarketService(AstralApi api) {
        this.api = api;
    }

    public record Listing(UUID id, UUID seller, String sellerName, String category, String itemId, UUID instance,
                          JsonObject equipment, long remaining, long unitPrice, String status,
                          Instant expiry, long proceeds, long quantity, Instant listedAt,
                          String statusReason, int sellerSlot) {
        public boolean expired() {
            return expiredAt(Instant.now());
        }

        public boolean expiredAt(Instant now) {
            return "EXPIRED".equalsIgnoreCase(status)
                    || ("ACTIVE".equalsIgnoreCase(status) && expiry != null && !expiry.isAfter(now));
        }

        public boolean needsExpiryReconfirmation(boolean shownAsExpired, Instant now) {
            return !shownAsExpired && expiredAt(now);
        }

        public boolean returnable() {
            return remaining > 0 && ("ACTIVE".equals(status) || "SUSPENDED".equals(status) || "EXPIRED".equals(status));
        }

        public boolean claimable() {
            return "SOLD".equals(status) && proceeds > 0;
        }
    }

    public record Page(List<Listing> listings, boolean hasNext, int usedSlots, int maxSlots,
                       int active, long completedTrades, String tier) {}
    public record Source(UUID entryId, long amount) {}
    public record Quote(long suggested, long minimum, long maximum) {}
    public record PendingPurchase(UUID operation, UUID account, UUID listing, long quantity) {}

    public Page listings(UUID account, boolean own, int page) throws IOException {
        var rows = listingPage(account, own, page);
        // API は page_size をオフセットにも使用するため、余分な1件は次ページから確認する。
        boolean next = rows.size() == PAGE_SIZE && !listingPage(account, own, page + 1).isEmpty();
        var summary = json(() -> api.commerceGet(BASE + "accounts/" + account + "/summary"), JsonElement::getAsJsonObject);
        try {
            return new Page(rows, next, integer(summary, "usedListingSlotCount", "activeListingCount"),
                    integer(summary, "maxListingSlotCount", "maxActiveListingCount"),
                    (int) Math.clamp(optionalAmount(summary, "activeListingCount", -1), -1, Integer.MAX_VALUE),
                    optionalAmount(summary, "completedTradeCount", -1), text(summary, "tier"));
        } catch (RuntimeException invalid) {
            throw new IOException("出品枠の取得結果を読み取れません", invalid);
        }
    }

    private List<Listing> listingPage(UUID account, boolean own, int page) throws IOException {
        String filter = own ? "status=ALL&sort=listed_desc&seller_account_id=" + account : "status=ACTIVE&sort=price_asc";
        String path = BASE + "listings?" + filter + "&page=" + page + "&page_size=" + PAGE_SIZE;
        return json(() -> api.commerceGet(path), rows -> list(rows, MarketService::listing));
    }

    public Quote quote(UUID account, MarketInventory.Selection selection) throws IOException {
        var body = item(selection);
        id(body, "accountId", account);
        body.addProperty("quantity", 1);
        return json(() -> api.commercePost(BASE + "price-quote", body), payload -> {
            var response = payload.getAsJsonObject();
            if (!selection.item().itemId().equalsIgnoreCase(text(response, "itemId"))
                    || !selection.item().category().equalsIgnoreCase(text(response, "itemCategory"))
                    || !Objects.equals(selection.item().instanceId(), uuid(response, "instanceId")))
                throw new IllegalArgumentException("出品予定の品と価格見積りが一致しません");
            return new Quote(amount(response, "suggestedUnitPrice"), amount(response, "allowedMinUnitPrice"),
                    amount(response, "allowedMaxUnitPrice"));
        });
    }

    public JsonObject create(UUID operation, UUID account, MarketInventory.Selection selection,
                             List<Source> sources, long quantity, long unitPrice) throws IOException {
        JsonObject body = item(selection);
        id(body, "operationId", operation);
        id(body, "sellerAccountId", account);
        id(body, "createdBy", account);
        body.addProperty("quantity", quantity);
        body.addProperty("unitPrice", unitPrice);
        body.addProperty("currencyId", "gold");
        var entries = new JsonArray();
        for (Source source : sources) {
            var row = new JsonObject();
            id(row, "inventoryEntryId", source.entryId());
            row.addProperty("quantity", source.amount());
            entries.add(row);
        }
        body.add("sourceEntries", entries);
        String receipt = BASE + "listing-create-results/" + operation + "?sellerAccountId=" + account;
        return postWithReceipt(BASE + "listings", body, receipt, result -> {
            requireId(result, "listingId");
            matchId(result, "sellerAccountId", account);
        });
    }

    public JsonObject purchase(Listing listing, UUID account, UUID operation, long quantity) throws IOException {
        var body = purchaseRequest(account, account, operation.toString(), quantity);
        return confirmPurchase(api.commercePost(listingPath(listing) + "/purchase", body), listing.id(), account);
    }

    public JsonObject cancel(Listing listing, UUID account, boolean expired) throws IOException {
        String key = "market-cancel-" + listing.id();
        var body = sellerRequest(account, key);
        body.addProperty("reason", expired ? "expired_claim" : "player_cancel");
        return postWithReceipt(listingPath(listing) + "/cancel", body,
                listingPath(listing) + "/cancel-result?sellerAccountId=" + account + "&idempotencyKey=" + key, result -> {
                    matchId(result, "listingId", listing.id());
                    matchId(result, "sellerAccountId", account);
                });
    }

    public JsonObject claim(Listing listing, UUID account) throws IOException {
        var result = api.commercePost(listingPath(listing) + "/claim-proceeds",
                sellerRequest(account, "market-proceeds-claim-" + listing.id()));
        matchId(result, "listingId", listing.id());
        return result;
    }

    public List<PendingPurchase> pending(UUID account) throws IOException {
        return json(() -> api.commerceGet(BASE + "web-purchases/pending/" + account),
                rows -> list(rows, row -> {
                    long quantity = amount(row, "quantity");
                    if (quantity < 1) throw new IllegalArgumentException("Web 購入の数量が不正です");
                    return new PendingPurchase(requiredUuid(row, "operationId"), requiredUuid(row, "buyerAccountId"),
                            requiredUuid(row, "listingId"), quantity);
                }));
    }

    public JsonObject processWeb(PendingPurchase pending, UUID player) throws IOException {
        UUID operation = pending.operation();
        var body = purchaseRequest(pending.account(), player, "web-" + operation.toString().replace("-", ""),
                pending.quantity());
        id(body, "webOperationId", operation);
        body.addProperty("preparedOnline", true);
        return confirmPurchase(api.commercePost(BASE + "web-purchases/" + operation + "/process", body),
                pending.listing(), pending.account());
    }

    @FunctionalInterface
    private interface Check {
        void validate(JsonObject result) throws AstralApi.CommerceUncertain;
    }

    private JsonObject postWithReceipt(String path, JsonObject body, String receipt, Check check) throws IOException {
        try {
            var result = api.commercePost(path, body);
            check.validate(result);
            return result;
        } catch (AstralApi.CommerceUncertain uncertain) {
            try {
                var found = json(() -> api.commerceGet(receipt), JsonElement::getAsJsonObject);
                check.validate(found);
                return found;
            } catch (IOException lookupFailed) {
                uncertain.addSuppressed(lookupFailed);
                throw uncertain;
            }
        }
    }

    private static JsonObject confirmPurchase(JsonObject result, UUID listing, UUID account)
            throws AstralApi.CommerceUncertain {
        requireId(result, "transactionId");
        matchId(result, "listingId", listing);
        matchId(result, "buyerAccountId", account);
        return result;
    }

    private static UUID requireId(JsonObject result, String key) throws AstralApi.CommerceUncertain {
        try {
            UUID value = uuid(result, key);
            if (value != null) return value;
        } catch (IllegalArgumentException invalid) {
            throw new AstralApi.CommerceUncertain("マーケットの確定IDが不正です", invalid);
        }
        throw new AstralApi.CommerceUncertain("マーケットの確定IDがありません");
    }

    private static void matchId(JsonObject result, String key, UUID expected) throws AstralApi.CommerceUncertain {
        if (!requireId(result, key).equals(expected))
            throw new AstralApi.CommerceUncertain("マーケットの確定IDが要求と一致しません");
    }

    private static JsonObject item(MarketInventory.Selection selection) {
        var row = selection.item();
        var body = new JsonObject();
        body.addProperty("itemCategory", row.category());
        body.addProperty("itemId", row.itemId());
        if (row.instanceId() != null) {
            body.addProperty("instanceType", row.instanceType());
            id(body, "instanceId", row.instanceId());
        }
        return body;
    }

    private static JsonObject sellerRequest(UUID account, String key) {
        var body = new JsonObject();
        id(body, "sellerAccountId", account);
        id(body, "updatedBy", account);
        body.addProperty("idempotencyKey", key);
        return body;
    }

    private static JsonObject purchaseRequest(UUID account, UUID updatedBy, String key, long quantity) {
        var body = new JsonObject();
        id(body, "buyerAccountId", account);
        id(body, "updatedBy", updatedBy);
        body.addProperty("idempotencyKey", key);
        body.addProperty("quantity", quantity);
        return body;
    }

    private static String listingPath(Listing listing) {
        return BASE + "listings/" + listing.id();
    }

    private static Listing listing(JsonObject row) {
        long remaining = row.get("remainingQuantity") instanceof JsonPrimitive current
                ? current.getAsLong() : amount(row, "quantity", 0);
        String status = requiredText(row, "status").toUpperCase(Locale.ROOT);
        return new Listing(requiredUuid(row, "listingId"), requiredUuid(row, "sellerAccountId"), text(row, "sellerAccountName"),
                requiredText(row, "itemCategory"), requiredText(row, "itemId"), uuid(row, "instanceId"),
                row.get("equipmentInstance") instanceof JsonObject gear ? gear : null,
                remaining, amount(row, "unitPrice"), status, date(requiredText(row, "expiresAt")),
                amount(row, "pendingProceeds", 0), optionalAmount(row, "quantity", remaining),
                optionalDate(row, "listedAt"), text(row, "statusReason"),
                (int) Math.clamp(optionalAmount(row, "sellerAccountSlotIndex", -1), -1, Integer.MAX_VALUE));
    }

    private static long optionalAmount(JsonObject row, String key, long fallback) {
        try {
            return amount(row, key, fallback);
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static Instant optionalDate(JsonObject row, String key) {
        String value = text(row, key);
        if (value == null || value.isBlank()) return null;
        try {
            return date(value);
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    private static Instant date(String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException noOffset) {
            return LocalDateTime.parse(text).toInstant(ZoneOffset.UTC);
        }
    }

    @FunctionalInterface
    private interface Read {
        JsonElement get() throws IOException;
    }

    private static <T> T json(Read read, Function<JsonElement, T> parse) throws IOException {
        var payload = read.get();
        try {
            return parse.apply(payload);
        } catch (RuntimeException invalid) {
            throw new IOException("マーケットの応答を読み取れません", invalid);
        }
    }

    private static <T> List<T> list(JsonElement rows, Function<JsonObject, T> parse) {
        var result = new ArrayList<T>();
        for (var row : rows.getAsJsonArray()) result.add(parse.apply(row.getAsJsonObject()));
        return List.copyOf(result);
    }

    private static void id(JsonObject row, String key, UUID value) {
        row.addProperty(key, value.toString());
    }

    private static UUID uuid(JsonObject row, String key) {
        String value = text(row, key);
        return value == null ? null : UUID.fromString(value);
    }

    private static UUID requiredUuid(JsonObject row, String key) {
        return UUID.fromString(requiredText(row, key));
    }

    private static String requiredText(JsonObject row, String key) {
        String value = text(row, key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("出品に必須項目がありません");
        return value;
    }

    private static String text(JsonObject row, String key) {
        return row.get(key) instanceof JsonPrimitive value ? value.getAsString() : null;
    }

    private static long amount(JsonObject row, String key) {
        return row.get(key).getAsLong();
    }

    private static long amount(JsonObject row, String key, long fallback) {
        return row.get(key) instanceof JsonPrimitive value ? value.getAsLong() : fallback;
    }

    private static int integer(JsonObject row, String key, String fallback) {
        return row.get(row.has(key) ? key : fallback).getAsInt();
    }
}
