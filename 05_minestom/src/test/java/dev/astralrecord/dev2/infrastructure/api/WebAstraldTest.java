package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class WebAstraldTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final UUID owner = UUID.randomUUID(), account = UUID.randomUUID(), operation = UUID.randomUUID();
    private final UUID boot = UUID.randomUUID(), lease = UUID.randomUUID(), entry = UUID.randomUUID(), inventory = UUID.randomUUID();
    private final WebAstrald.Pending pending = new WebAstrald.Pending(operation, account);

    @Test public void loopbackUsesRegisteredBootAndCurrentAccountProofAndNeverAutomaticallyRetries() throws Exception {
        var fakeRuntime = new CharacterRuntimeFixtureTest.Server();
        var receivedLease = new AtomicReference<JsonObject>();
        var failure = new AtomicReference<Throwable>();
        var submissions = new AtomicInteger();
        var pendingReads = new AtomicInteger();
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            http.setExecutor(workers);
            http.createContext("/api/", exchange -> {
                try (exchange) {
                    String path = exchange.getRequestURI().getPath().substring("/api/".length());
                    var raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    JsonObject body = raw.isEmpty() ? null : JsonParser.parseString(raw).getAsJsonObject();
                    assertEquals("fixture-api", exchange.getRequestHeaders().getFirst("X-Api-Key"));
                    int status = 200;
                    String json;
                    if (path.startsWith("skilltree/runtime/servers/") || path.startsWith("account-skilltree/")) {
                        var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
                        exchange.getRequestHeaders().forEach((key, values) -> headers.put(key, values.getFirst()));
                        if (path.endsWith("/sessions")) receivedLease.set(body.deepCopy());
                        json = fakeRuntime.request(exchange.getRequestMethod(), path, body, headers).toString();
                    } else if (path.equals("User/" + owner)) {
                        json = "{\"uuid\":\"%s\",\"accountId\":\"%s\",\"isDeleted\":false}".formatted(owner, account);
                    } else if (path.equals("Account")) {
                        json = """
                                [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0}]
                                """.formatted(account, owner);
                    } else if (path.equals("web/astrald-shop/server-boost/purchases/pending/" + account)) {
                        assertEquals("GET", exchange.getRequestMethod());
                        assertNull(body);
                        pendingReads.incrementAndGet();
                        json = "[{\"operationId\":\"%s\",\"accountId\":\"%s\"}]".formatted(operation, account);
                    } else if (path.equals("web/astrald-shop/server-boost/purchases/" + operation + "/process")) {
                        assertEquals("POST", exchange.getRequestMethod());
                        assertEquals(account.toString(), body.get("accountId").getAsString());
                        assertEquals("Dev2", body.get("serverId").getAsString());
                        assertTrue(body.get("preparedOnline").getAsBoolean());
                        var proof = receivedLease.get();
                        for (var key : List.of("serverSessionId", "accountSessionId", "accountLeaseToken"))
                            assertEquals(proof.get(key), body.get(key));
                        assertEquals(64, body.get("accountLeaseToken").getAsString().length());
                        assertFalse(body.has("definitionGenerationId"));
                        if (submissions.incrementAndGet() == 1) {
                            status = 503;
                            json = "{\"reason\":\"raw-response-must-not-escape\"}";
                        } else json = completed("legacy-game", "dev2").toString();
                    } else throw new AssertionError(path);
                    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } catch (Exception | AssertionError invalid) {
                    failure.compareAndSet(null, invalid);
                }
            });
            http.start();
            var api = new AstralApi(config(http.getAddress().getPort()));
            try {
                api.startCharacterRuntime();
                assertTrue(api.characterRuntimeReady());
                var actualLease = api.openCharacterRuntime(owner, account);
                assertThrows(IOException.class, () -> api.webAstrald("other-game"));
                var transport = api.webAstrald("DEV2");
                assertThrows(IOException.class, () -> transport.pending(UUID.randomUUID(), account, actualLease));
                assertEquals(0, pendingReads.get());
                assertEquals(List.of(pending), transport.pending(owner, account, actualLease));
                assertThrows(IOException.class, () -> transport.process(owner, account, UUID.randomUUID(), pending));
                assertEquals(0, submissions.get());
                var uncertain = assertThrows(WebAstrald.Uncertain.class,
                        () -> transport.process(owner, account, actualLease, pending));
                assertNull(uncertain.getCause());
                assertFalse(uncertain.getMessage().contains("raw-response"));
                assertEquals(1, submissions.get());

                var confirmed = transport.process(owner, account, actualLease, pending);
                assertEquals(WebAstrald.Status.COMPLETED, confirmed.status());
                assertEquals(pending, confirmed.operation());
                assertEquals(List.of(entry), confirmed.affectedEntryIds());
                assertEquals(Long.valueOf(7), confirmed.paidAstraldBalance());
                assertEquals(Long.valueOf(3), confirmed.eventCursor());
                assertEquals("dev2", confirmed.currentServerBoost().get("channelId").getAsString());
                confirmed.inventorySnapshot().remove("accountId");
                assertEquals(account.toString(), confirmed.inventorySnapshot().get("accountId").getAsString());
                assertEquals(2, submissions.get());

                api.closeCharacterRuntime(account, actualLease);
                assertThrows(IOException.class, () -> transport.process(owner, account, actualLease, pending));
                assertEquals(2, submissions.get());
                assertNull(failure.get());
            } finally { api.stopCharacterRuntime(); }
            http.stop(0);
        } finally { http.stop(0); }
    }

    @Test public void rejectsWrongIdentityNonterminalResponsesAndWalletThatDoesNotMatchSourceRows() {
        var good = completed("dev2", "dev2");
        var wrongOperation = good.deepCopy();
        wrongOperation.addProperty("operationId", UUID.randomUUID().toString());
        var wrongOwner = good.deepCopy();
        wrongOwner.getAsJsonObject("inventorySnapshot").addProperty("accountId", UUID.randomUUID().toString());
        var wrongBalance = good.deepCopy();
        wrongBalance.addProperty("paidAstraldBalance", 8);
        var wrongCoverage = good.deepCopy();
        wrongCoverage.getAsJsonObject("inventorySnapshot").add("coveredEntryIds", new JsonArray());
        var wrongBenefit = good.deepCopy();
        wrongBenefit.getAsJsonObject("benefits").addProperty("accountId", UUID.randomUUID().toString());
        var wrongRealm = completed("dev2", "other-game");
        var malformed = good.deepCopy();
        malformed.addProperty("paidAstraldBalance", 7.5);
        for (var value : List.of(wrongOperation, wrongOwner, wrongBalance, wrongCoverage, wrongBenefit, wrongRealm, malformed)) {
            var adapter = adapter(new AtomicBoolean(true), (method, route, request) -> new AstralApi.Reply(200, value.toString()));
            assertThrows(WebAstrald.Uncertain.class, () -> adapter.process(owner, account, lease, pending));
        }
        for (int status : List.of(404, 409, 429)) {
            var adapter = adapter(new AtomicBoolean(true), (method, route, request) -> new AstralApi.Reply(status, good.toString()));
            assertThrows(WebAstrald.Uncertain.class, () -> adapter.process(owner, account, lease, pending));
        }
    }

    @Test public void resolvedRejectionDoesNotAuthorizeAnyLocalMutation() throws Exception {
        var declined = identity();
        declined.addProperty("status", "REJECTED");
        declined.addProperty("reason", "boost_already_active");
        var adapter = adapter(new AtomicBoolean(true), (method, route, request) -> new AstralApi.Reply(409, declined.toString()));
        var outcome = adapter.process(owner, account, lease, pending);
        assertEquals(WebAstrald.Status.REJECTED, outcome.status());
        assertEquals("boost_already_active", outcome.reason());
        assertTrue(outcome.affectedEntryIds().isEmpty());
        assertNull(outcome.inventorySnapshot());
        assertNull(outcome.paidAstraldBalance());
        assertNull(outcome.currentServerBoost());
        declined.addProperty("paidAstraldBalance", 1);
        assertThrows(WebAstrald.Uncertain.class, () -> adapter.process(owner, account, lease, pending));
    }

    @Test public void historicalBoostNeverAppliesAndAnOwnerChangeSuppressesEvenAValidReply() throws Exception {
        var historic = completed("legacy-game", "legacy-game");
        var current = new AtomicBoolean(true);
        var adapter = adapter(current, (method, route, request) -> new AstralApi.Reply(200, historic.toString()));
        var outcome = adapter.process(owner, account, lease, pending);
        assertNull(outcome.currentServerBoost());
        assertEquals(Long.valueOf(7), outcome.paidAstraldBalance());
        assertEquals(Long.valueOf(3), outcome.eventCursor());

        adapter = adapter(current, (method, route, request) -> {
            current.set(false);
            return new AstralApi.Reply(200, historic.toString());
        });
        var changing = adapter;
        assertThrows(WebAstrald.Uncertain.class, () -> changing.process(owner, account, lease, pending));
    }

    @Test public void pendingRejectsForeignAccountsAndDuplicateOperationIds() {
        var foreign = identity();
        foreign.addProperty("accountId", UUID.randomUUID().toString());
        for (String row : List.of("[" + foreign + "]", "[" + identity() + "," + identity() + "]")) {
            var adapter = adapter(new AtomicBoolean(true), (method, route, request) -> new AstralApi.Reply(200, row));
            assertThrows(IOException.class, () -> adapter.pending(owner, account, lease));
        }
    }

    private Path config(int port) throws Exception {
        var root = temporary.newFolder().toPath();
        var config = Files.createDirectories(root.resolve("config"));
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        String endpoint = "http://127.0.0.1:" + port + "/api";
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"%s","placement_base":"%s","api_key":"fixture-api"}
                """.formatted(endpoint, endpoint));
        CharacterRuntimeFixtureTest.writeConfig(config);
        var trust = KeyStore.getInstance(Path.of(System.getProperty("java.home"), "lib", "security", "cacerts").toFile(),
                "changeit".toCharArray());
        Files.write(config.resolve("api-ca.der"), trust.getCertificate(trust.aliases().nextElement()).getEncoded());
        return root;
    }

    private JsonObject identity() {
        var root = new JsonObject();
        root.addProperty("operationId", operation.toString());
        root.addProperty("accountId", account.toString());
        return root;
    }

    private JsonObject completed(String origin, String settled) {
        var root = identity();
        root.addProperty("status", "COMPLETED");
        root.addProperty("paidAstraldBalance", 7);
        root.addProperty("channelId", origin);
        root.addProperty("eventCursor", 3);
        var ids = new JsonArray();
        ids.add(entry.toString());
        root.add("affectedInventoryEntryIds", ids);
        var snapshot = new JsonObject();
        snapshot.addProperty("accountId", account.toString());
        snapshot.addProperty("currencyInventoryId", inventory.toString());
        snapshot.add("coveredEntryIds", ids.deepCopy());
        var paid = new JsonObject();
        paid.addProperty("inventoryEntryId", entry.toString());
        paid.addProperty("inventoryId", inventory.toString());
        paid.addProperty("itemId", "99a00021");
        paid.addProperty("quantity", 7);
        paid.addProperty("isDeleted", false);
        var rows = new JsonArray();
        rows.add(paid);
        snapshot.add("entries", rows);
        snapshot.add("currencyEntries", rows.deepCopy());
        root.add("inventorySnapshot", snapshot);
        var benefits = new JsonObject();
        benefits.addProperty("accountId", account.toString());
        benefits.addProperty("instancePriorityUses", 0);
        benefits.addProperty("astralderDailyCreditsRemaining", 0);
        benefits.addProperty("vipTier", "NONE");
        root.add("benefits", benefits);
        var boost = new JsonObject();
        boost.addProperty("channelId", settled);
        root.add("boost", boost);
        return root;
    }

    private WebAstrald adapter(AtomicBoolean current, WebAstrald.Transport transport) {
        return new WebAstrald("dev2", new WebAstrald.Authority() {
            @Override public JsonObject proof(UUID player, UUID currentAccount, UUID currentLease) {
                var proof = new JsonObject();
                proof.addProperty("serverId", "Dev2");
                proof.addProperty("serverSessionId", boot.toString());
                proof.addProperty("accountSessionId", lease.toString());
                proof.addProperty("accountLeaseToken", "0".repeat(64));
                return proof;
            }
            @Override public boolean current(UUID player, UUID currentAccount, UUID currentLease) {
                return current.get() && owner.equals(player) && account.equals(currentAccount) && lease.equals(currentLease);
            }
        }, transport);
    }
}
