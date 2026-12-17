package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** API の保留 Web 購入。ゲーム保存キューと照合を受け持たず、権限と受領結果だけを確認する。 */
public final class WebAstrald {
    private static final String ROOT = "web/astrald-shop/server-boost/purchases";
    private static final UUID EMPTY = new UUID(0L, 0L);
    private static final int MAX_RESPONSE = 1024 * 1024;
    // Mirrors the existing API DonationRules identifier, not the free Astrald currency.
    private static final String PAID_ASTRALD = "99a00021";

    interface Authority {
        JsonObject proof(UUID owner, UUID account, UUID lease) throws IOException;
        boolean current(UUID owner, UUID account, UUID lease);
    }

    @FunctionalInterface
    interface Transport {
        AstralApi.Reply request(String method, String relativePath, JsonObject body) throws IOException;
    }

    private final String canonical;
    private final Authority authority;
    private final Transport transport;

    WebAstrald(String canonical, Authority authority, Transport transport) {
        this.canonical = Objects.requireNonNull(canonical);
        this.authority = Objects.requireNonNull(authority);
        this.transport = Objects.requireNonNull(transport);
    }

    public record Pending(UUID operationId, UUID accountId) {
        public Pending { requiredId(operationId); requiredId(accountId); }
    }

    public enum Status { COMPLETED, REJECTED }

    /** A terminal receipt is bound to the exact operation/account. Only canonical boost data may update this server. */
    public record Receipt(Pending operation, Status status, String reason, List<UUID> affectedEntryIds,
                          Long paidAstraldBalance, JsonObject inventorySnapshot, JsonObject benefits,
                          JsonObject currentServerBoost, Long eventCursor) {
        public Receipt {
            affectedEntryIds = List.copyOf(affectedEntryIds);
            inventorySnapshot = copy(inventorySnapshot);
            benefits = copy(benefits);
            currentServerBoost = copy(currentServerBoost);
        }
        @Override public JsonObject inventorySnapshot() { return copy(inventorySnapshot); }
        @Override public JsonObject benefits() { return copy(benefits); }
        @Override public JsonObject currentServerBoost() { return copy(currentServerBoost); }
    }

    /** No authoritative result: keep the same operation ID and reconcile only under a current save-lane owner. */
    public static final class Uncertain extends IOException {
        private Uncertain() { super("Web購入の確定結果を照合できません"); }
    }

    public List<Pending> pending(UUID owner, UUID account, UUID lease) throws IOException {
        requireCurrent(owner, account, lease);
        try {
            var reply = transport.request("GET", ROOT + "/pending/" + account, null);
            if (reply.status() != 200) throw new IOException("HTTP " + reply.status());
            var operations = new LinkedHashSet<UUID>();
            var result = new ArrayList<Pending>();
            for (var item : json(reply.body()).getAsJsonArray()) {
                var row = item.getAsJsonObject();
                var operation = id(row, "operationId");
                if (!account.equals(id(row, "accountId")) || !operations.add(operation)) throw new IllegalArgumentException();
                result.add(new Pending(operation, account));
            }
            requireCurrent(owner, account, lease);
            return List.copyOf(result);
        } catch (IOException | RuntimeException failure) {
            throw new IOException("Web購入の保留一覧を確認できません", failure);
        }
    }

    /**
     * Call only from the account's save lane, after a definitive save of local inventory.
     * Requests once, with current CharacterRuntime proof. No automatic write retry or local mutation.
     */
    public Receipt process(UUID owner, UUID account, UUID lease, Pending pending) throws IOException {
        requireCurrent(owner, account, lease);
        if (pending == null || !account.equals(pending.accountId())) throw new IOException("Web購入の保存先が不正です");
        JsonObject request = new JsonObject();
        try {
            var proof = authority.proof(owner, account, lease);
            String serverId = text(proof, "serverId");
            String token = text(proof, "accountLeaseToken");
            if (!canonical.equalsIgnoreCase(serverId) || !lease.equals(id(proof, "accountSessionId"))
                    || !token.matches("[0-9a-f]{64}")) throw new IllegalArgumentException();
            request.addProperty("preparedOnline", true);
            request.addProperty("accountId", account.toString());
            request.addProperty("serverId", serverId);
            request.addProperty("serverSessionId", id(proof, "serverSessionId").toString());
            request.addProperty("accountSessionId", lease.toString());
            request.addProperty("accountLeaseToken", token);
        } catch (IOException | RuntimeException invalid) {
            throw new IOException("現在の参加セッションでWeb購入を確定できません");
        }
        requireCurrent(owner, account, lease);
        try {
            var reply = transport.request("POST", ROOT + "/" + pending.operationId() + "/process", request);
            var receipt = confirmed(reply, pending);
            requireCurrent(owner, account, lease);
            return receipt;
        } catch (IOException | RuntimeException missing) {
            // Never retain the proof, response body, or credentials in diagnostics.
            throw new Uncertain();
        }
    }

    private Receipt confirmed(AstralApi.Reply reply, Pending pending) {
        if (reply.status() != 200 && reply.status() != 409) throw new IllegalArgumentException();
        var root = json(reply.body()).getAsJsonObject();
        if (!pending.operationId().equals(id(root, "operationId")) || !pending.accountId().equals(id(root, "accountId")))
            throw new IllegalArgumentException();
        var status = Status.valueOf(text(root, "status"));
        if (status == Status.REJECTED && reply.status() == 409) {
            String reason = text(root, "reason");
            for (String field : List.of("paidAstraldBalance", "inventorySnapshot", "benefits", "boost", "eventCursor"))
                if (present(root, field)) throw new IllegalArgumentException();
            if (present(root, "affectedInventoryEntryIds") && !array(root, "affectedInventoryEntryIds").isEmpty())
                throw new IllegalArgumentException();
            return new Receipt(pending, status, reason, List.of(), null, null, null, null, null);
        }
        if (status != Status.COMPLETED || reply.status() != 200 || present(root, "reason")) throw new IllegalArgumentException();

        long balance = integer(root, "paidAstraldBalance", 0);
        var affected = ids(array(root, "affectedInventoryEntryIds"));
        var snapshot = root.getAsJsonObject("inventorySnapshot");
        var benefits = root.getAsJsonObject("benefits");
        if (affected.isEmpty() || !pending.accountId().equals(id(snapshot, "accountId"))
                || !pending.accountId().equals(id(benefits, "accountId"))
                || !affected.equals(ids(array(snapshot, "coveredEntryIds")))) throw new IllegalArgumentException();
        validateInventory(snapshot, affected, balance);
        integer(benefits, "instancePriorityUses", 0);
        integer(benefits, "astralderDailyCreditsRemaining", 0);
        if (!Set.of("NONE", "DONER", "ASTRALDER").contains(text(benefits, "vipTier"))) throw new IllegalArgumentException();

        JsonObject boost = null;
        Long cursor = null;
        if (present(root, "channelId")) {
            String original = serverId(text(root, "channelId"));
            var settled = root.getAsJsonObject("boost");
            String target = serverId(text(settled, "channelId"));
            cursor = integer(root, "eventCursor", 1);
            if (canonical.equalsIgnoreCase(target)) {
                validateBoost(settled);
                boost = settled;
            } else if (!original.equalsIgnoreCase(target)) {
                // Historical receipts may still describe their original scope, but cannot affect this process.
                throw new IllegalArgumentException();
            }
        } else if (present(root, "boost") || present(root, "eventCursor")) {
            throw new IllegalArgumentException();
        }
        return new Receipt(pending, status, null, List.copyOf(affected), balance, snapshot, benefits, boost, cursor);
    }

    private static void validateInventory(JsonObject snapshot, Set<UUID> affected, long balance) {
        UUID currency = id(snapshot, "currencyInventoryId");
        var currencyEntries = new java.util.HashMap<UUID, JsonObject>();
        long total = 0;
        for (var value : array(snapshot, "currencyEntries")) {
            var row = value.getAsJsonObject();
            UUID entry = id(row, "inventoryEntryId");
            if (!currency.equals(id(row, "inventoryId")) || currencyEntries.put(entry, row) != null
                    || !(row.get("isDeleted") instanceof JsonPrimitive deleted) || !deleted.isBoolean() || deleted.getAsBoolean())
                throw new IllegalArgumentException();
            long quantity = integer(row, "quantity", 1);
            String item = text(row, "itemId");
            if (PAID_ASTRALD.equals(item)) total = Math.addExact(total, quantity);
            else if (affected.contains(entry)) throw new IllegalArgumentException();
        }
        if (balance != total) throw new IllegalArgumentException();
        var found = new LinkedHashSet<UUID>();
        for (var value : array(snapshot, "entries")) {
            var row = value.getAsJsonObject();
            UUID entry = id(row, "inventoryEntryId");
            if (!affected.contains(entry) || !found.add(entry) || !row.equals(currencyEntries.get(entry)))
                throw new IllegalArgumentException();
        }
        // A covered ID omitted from both arrays represents a removed stack; a live covered entry must be in both.
        if (affected.stream().anyMatch(entry -> currencyEntries.containsKey(entry) != found.contains(entry)))
            throw new IllegalArgumentException();
    }

    private static void validateBoost(JsonObject boost) {
        for (String field : List.of("exp", "drop")) if (present(boost, field)) {
            var effect = boost.getAsJsonObject(field);
            var multiplier = effect.get("multiplier");
            if (!(multiplier instanceof JsonPrimitive numeric) || !numeric.isNumber()
                    || !Double.isFinite(numeric.getAsDouble()) || numeric.getAsDouble() < 1.1d || numeric.getAsDouble() > 2d)
                throw new IllegalArgumentException();
            id(effect, "operationId");
            String expiry = text(effect, "expiresAt");
            try { Instant.parse(expiry); } catch (java.time.format.DateTimeParseException legacy) { LocalDateTime.parse(expiry); }
        }
    }

    private void requireCurrent(UUID owner, UUID account, UUID lease) throws IOException {
        if (owner == null || account == null || lease == null || EMPTY.equals(owner) || EMPTY.equals(account)
                || EMPTY.equals(lease) || !authority.current(owner, account, lease))
            throw new IOException("Web購入の参加セッションが変わりました");
    }

    private static JsonElement json(String raw) {
        if (raw == null || raw.length() > MAX_RESPONSE) throw new IllegalArgumentException();
        return JsonParser.parseString(raw);
    }

    private static JsonArray array(JsonObject object, String key) { return object.getAsJsonArray(key); }
    private static JsonObject copy(JsonObject object) { return object == null ? null : object.deepCopy(); }
    private static boolean present(JsonObject object, String key) { return object.has(key) && !object.get(key).isJsonNull(); }

    private static long integer(JsonObject row, String key, long minimum) {
        if (!(row.get(key) instanceof JsonPrimitive value) || !value.isNumber()) throw new IllegalArgumentException();
        long result = value.getAsBigDecimal().longValueExact();
        if (result < minimum) throw new IllegalArgumentException();
        return result;
    }

    private static Set<UUID> ids(JsonArray raw) {
        var result = new LinkedHashSet<UUID>();
        for (var value : raw) if (!result.add(id(text(value)))) throw new IllegalArgumentException();
        return result;
    }

    private static UUID id(JsonObject row, String key) { return id(text(row, key)); }
    private static UUID id(String value) {
        var id = requiredId(UUID.fromString(value));
        if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
        return id;
    }
    private static UUID requiredId(UUID id) {
        if (id == null || EMPTY.equals(id)) throw new IllegalArgumentException();
        return id;
    }
    private static String serverId(String value) {
        if (!value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}")) throw new IllegalArgumentException();
        return value;
    }
    private static String text(JsonObject row, String key) { return text(row.get(key)); }
    private static String text(JsonElement value) {
        if (!(value instanceof JsonPrimitive raw) || !raw.isString() || raw.getAsString().isBlank())
            throw new IllegalArgumentException();
        return raw.getAsString();
    }
}
