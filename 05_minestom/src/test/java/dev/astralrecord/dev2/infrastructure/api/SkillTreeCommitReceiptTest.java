package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SkillTreeCommitReceiptTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final UUID account = UUID.randomUUID(), operation = UUID.randomUUID();
    private static final long REVISION = 9_007_199_254_740_993L;
    private static final int VERSION = 4;

    @Test public void aMissingReceiptIsIndeterminateUntilTheSameAttemptCompletes() throws Exception {
        var reads = new AtomicInteger();
        var api = api(() -> reads.getAndIncrement() == 0
                ? new AstralApi.Reply(404, "") : new AstralApi.Reply(200, completed().toString()));

        assertEquals(Optional.empty(), api.findSkillTreeCommit(account, operation, VERSION, REVISION));
        var expected = new AstralApi.SkillTreeCommitReceipt(VERSION, REVISION);
        assertEquals(Optional.of(expected), api.findSkillTreeCommit(account, operation, VERSION, REVISION));
        assertEquals(Optional.of(expected), api.findSkillTreeCommit(account, operation, VERSION, REVISION));
        assertEquals(3, reads.get());
    }

    @Test public void aDifferentOrMalformedAcknowledgementNeverConfirmsThisAttempt() throws Exception {
        List<Consumer<JsonObject>> changes = List.of(
                body -> body.addProperty("status", "PENDING"),
                body -> body.getAsJsonObject("ack").addProperty("accountId", UUID.randomUUID().toString()),
                body -> body.getAsJsonObject("ack").addProperty("snapshotId", UUID.randomUUID().toString()),
                body -> body.getAsJsonObject("ack").remove("skillTree"),
                body -> section(body).addProperty("version", VERSION - 1),
                body -> section(body).addProperty("version", VERSION + 0.5),
                body -> section(body).addProperty("clientRevision", REVISION - 1),
                body -> section(body).addProperty("clientRevision", Long.toString(REVISION)),
                body -> section(body).add("clientRevision", JsonParser.parseString("9223372036854775808")),
                body -> section(body).add("operation", JsonParser.parseString("{\"status\":\"APPLIED\"}")));
        var response = completed();
        var api = api(() -> new AstralApi.Reply(200, response.toString()));

        for (var change : changes) {
            response.deepCopy().keySet().forEach(response::remove);
            completed().entrySet().forEach(entry -> response.add(entry.getKey(), entry.getValue()));
            change.accept(response);
            assertThrows(IOException.class, () -> api.findSkillTreeCommit(account, operation, VERSION, REVISION));
        }
    }

    @Test public void aTransportFailureDoesNotFallBackToAnotherWrite() throws Exception {
        var reads = new AtomicInteger();
        var api = api(() -> {
            reads.incrementAndGet();
            return new AstralApi.Reply(503, "");
        });
        assertThrows(IOException.class, () -> api.findSkillTreeCommit(account, operation, VERSION, REVISION));
        assertEquals(1, reads.get());
    }

    private JsonObject completed() {
        var body = new JsonObject();
        body.addProperty("status", "COMPLETED");
        var ack = new JsonObject();
        ack.addProperty("snapshotId", operation.toString());
        ack.addProperty("accountId", account.toString());
        var skillTree = new JsonObject();
        skillTree.addProperty("version", VERSION);
        skillTree.addProperty("clientRevision", REVISION);
        ack.add("skillTree", skillTree);
        body.add("ack", ack);
        return body;
    }

    private static JsonObject section(JsonObject body) {
        return body.getAsJsonObject("ack").getAsJsonObject("skillTree");
    }

    private AstralApi api(java.util.function.Supplier<AstralApi.Reply> responses) throws IOException {
        var root = folder.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config"));
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","force":false}
                """);
        return new AstralApi(root, request -> {
            assertEquals("GET", request.method());
            assertEquals("/api/player-state/snapshots/" + operation, request.uri().getPath());
            assertEquals("accountId=" + account, request.uri().getQuery());
            return responses.get();
        });
    }
}
