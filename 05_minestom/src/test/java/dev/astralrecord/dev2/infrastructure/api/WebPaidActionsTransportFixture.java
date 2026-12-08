package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/** メモリのAPI正本を更新してから初回の応答だけを失う。ネットワークは開かない。 */
public final class WebPaidActionsTransportFixture {
    private static final String ROOT = "/api/web/astrald-shop/server-boost/purchases";
    public static final String PAID = "99a00021";
    public final StorageTransportFixture storage = new StorageTransportFixture();
    public final UUID operation = UUID.randomUUID();
    public final UUID paidEntry = storage.addItem(Kind.CURRENCY, null, PAID, 100);
    private final UUID wallet = storage.inventory(Kind.CURRENCY);
    private final List<UUID> attemptedLeases = new ArrayList<>();
    private final List<UUID> attemptedOperations = new ArrayList<>();
    private final long finalBalance = 60;
    private int debits, pendingReads;
    private UUID firstBoot;

    public AstralApi connect(Path root) throws IOException { return storage.connect(root, this::send); }
    public synchronized int debits() { return debits; }
    public synchronized int pendingReads() { return pendingReads; }
    public synchronized List<UUID> attemptedLeases() { return List.copyOf(attemptedLeases); }
    public synchronized List<UUID> attemptedOperations() { return List.copyOf(attemptedOperations); }

    private AstralApi.Reply send(HttpRequest request) throws IOException, InterruptedException {
        assertEquals("fixture", request.headers().firstValue("X-Api-Key").orElseThrow());
        var path = request.uri().getPath();
        if ("GET".equals(request.method()) && path.equals(ROOT + "/pending/" + storage.accountId())) {
            synchronized (this) {
                pendingReads++;
                var rows = new JsonArray();
                if (debits == 0) rows.add(identity());
                return json(rows.toString());
            }
        }
        if ("POST".equals(request.method()) && path.startsWith(ROOT + "/") && path.endsWith("/process")) {
            var id = UUID.fromString(path.substring(ROOT.length() + 1, path.length() - "/process".length()));
            var posted = requestBody(request);
            assertEquals(operation, id);
            assertEquals(storage.accountId().toString(), posted.get("accountId").getAsString());
            assertEquals("Dev2", posted.get("serverId").getAsString());
            assertTrue(posted.get("preparedOnline").getAsBoolean());
            assertFalse(posted.has("definitionGenerationId"));
            assertTrue(posted.get("accountLeaseToken").getAsString().matches("[0-9a-f]{64}"));
            synchronized (this) {
                UUID boot = UUID.fromString(posted.get("serverSessionId").getAsString());
                if (firstBoot == null) firstBoot = boot;
                else assertEquals(firstBoot, boot);
                attemptedOperations.add(id);
                attemptedLeases.add(UUID.fromString(posted.get("accountSessionId").getAsString()));
                if (debits == 0) {
                    storage.updateQuantityOutsideSession(paidEntry, finalBalance);
                    debits++;
                    throw new IOException("fixture: terminal receipt lost after commit");
                }
                return json(receipt().toString());
            }
        }
        var upstream = storage.send(request);
        if (path.equals("/api/Inventory/" + wallet + "/entries") && upstream.status() == 200) {
            var rows = JsonParser.parseString(upstream.body()).getAsJsonArray();
            for (var item : rows) {
                var row = item.getAsJsonObject();
                if (PAID.equals(row.get("itemId").getAsString())) row.addProperty("itemCategory", "currency");
            }
            return json(rows.toString());
        }
        return upstream;
    }

    private JsonObject identity() {
        var object = new JsonObject();
        object.addProperty("operationId", operation.toString());
        object.addProperty("accountId", storage.accountId().toString());
        return object;
    }

    private JsonObject receipt() {
        var object = identity();
        object.addProperty("status", "COMPLETED");
        object.addProperty("paidAstraldBalance", finalBalance);
        object.addProperty("channelId", "Dev2");
        object.addProperty("eventCursor", 8);
        var ids = new JsonArray();
        ids.add(paidEntry.toString());
        object.add("affectedInventoryEntryIds", ids);
        var snapshot = new JsonObject();
        snapshot.addProperty("accountId", storage.accountId().toString());
        snapshot.addProperty("currencyInventoryId", wallet.toString());
        snapshot.add("coveredEntryIds", ids.deepCopy());
        var paid = new JsonObject();
        paid.addProperty("inventoryEntryId", paidEntry.toString());
        paid.addProperty("inventoryId", wallet.toString());
        paid.addProperty("itemId", PAID);
        paid.addProperty("quantity", finalBalance);
        paid.addProperty("isDeleted", false);
        var entries = new JsonArray();
        entries.add(paid);
        snapshot.add("entries", entries);
        snapshot.add("currencyEntries", entries.deepCopy());
        object.add("inventorySnapshot", snapshot);
        var benefits = new JsonObject();
        benefits.addProperty("accountId", storage.accountId().toString());
        benefits.addProperty("instancePriorityUses", 2);
        benefits.addProperty("astralderDailyCreditsRemaining", 0);
        benefits.addProperty("vipTier", "NONE");
        object.add("benefits", benefits);
        var boost = new JsonObject();
        boost.addProperty("channelId", "dev2");
        var effect = new JsonObject();
        effect.addProperty("multiplier", 1.4);
        effect.addProperty("expiresAt", Instant.now().plusSeconds(1200).toString());
        effect.addProperty("operationId", operation.toString());
        effect.addProperty("activatorAccountName", "Fixture");
        boost.add("exp", effect);
        var windows = new JsonArray();
        windows.add(effect.deepCopy());
        boost.add("expWindows", windows);
        boost.add("dropWindows", new JsonArray());
        object.add("boost", boost);
        return object;
    }

    private static AstralApi.Reply json(String body) { return new AstralApi.Reply(200, body); }

    private static JsonObject requestBody(HttpRequest request) throws IOException {
        var body = new ByteArrayOutputStream();
        var read = new CompletableFuture<JsonObject>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            @Override public void onNext(ByteBuffer value) {
                byte[] bytes = new byte[value.remaining()];
                value.get(bytes);
                body.writeBytes(bytes);
            }
            @Override public void onError(Throwable error) { read.completeExceptionally(error); }
            @Override public void onComplete() {
                try {
                    read.complete(JsonParser.parseString(body.toString(StandardCharsets.UTF_8)).getAsJsonObject());
                } catch (RuntimeException invalid) {
                    read.completeExceptionally(invalid);
                }
            }
        });
        try {
            return read.get(2, TimeUnit.SECONDS);
        } catch (Exception invalid) {
            throw new IOException("fixture: missing fake request");
        }
    }
}
