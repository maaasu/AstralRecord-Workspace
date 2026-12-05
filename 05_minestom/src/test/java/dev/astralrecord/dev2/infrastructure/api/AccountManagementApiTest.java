package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.UUID;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class AccountManagementApiTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private final UUID owner = UUID.randomUUID();
    private final UUID previous = UUID.randomUUID();
    private final UUID replacement = UUID.randomUUID();
    private final UUID source = UUID.randomUUID();
    private final ArrayDeque<Exchange> expected = new ArrayDeque<>();
    private AccountManagementApi api;

    private record Exchange(String method, String path, String payload, int status, String response) {}

    @Before
    public void setUp() throws IOException {
        var root = temporary.getRoot().toPath();
        var config = root.resolve("config");
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        api = new AccountManagementApi(new AstralApi(root, request -> {
            var exchange = expected.removeFirst();
            assertEquals(exchange.method(), request.method());
            assertEquals(exchange.path(), request.uri().getRawPath()
                    + (request.uri().getRawQuery() == null ? "" : "?" + request.uri().getRawQuery()));
            assertEquals("fixture", request.headers().firstValue("X-Api-Key").orElseThrow());
            if (exchange.payload() == null) assertTrue(request.bodyPublisher().orElseThrow().contentLength() == 0);
            else assertEquals(JsonParser.parseString(exchange.payload()), CharacterRuntimeFixtureTest.body(request));
            return new AstralApi.Reply(exchange.status(), exchange.response());
        }));
    }

    @Test
    public void firstJoinUsesSlotZeroAndSelectsItWithTheSystemActor() throws IOException {
        reply("GET", "User/" + owner, null, 200, user(null));
        reply("GET", "Account?user_id=" + owner, null, 200, "[]");
        reply("POST", "Account", """
                {"userId":"%s","accountName":"Fixture","slotIndex":0,"mode":0,"createdBy":"%s"}
                """.formatted(owner, AccountManagementApi.SYSTEM_USER), 201,
                account(previous, owner, 0, 0, true));
        replySelection(previous, 0);
        api.ensureSelected(owner, "Fixture");
        assertTrue(expected.isEmpty());
    }

    @Test
    public void simultaneousInitialCreationRereadsTheFixedSlot() throws IOException {
        reply("GET", "User/" + owner, null, 200, user(null));
        reply("GET", "Account?user_id=" + owner, null, 200, "[]");
        reply("POST", "Account", """
                {"userId":"%s","accountName":"Fixture","slotIndex":0,"mode":0,"createdBy":"%s"}
                """.formatted(owner, AccountManagementApi.SYSTEM_USER), 409, "{}");
        reply("GET", "Account?user_id=" + owner, null, 200,
                "[" + account(previous, owner, 0, 0, true) + "]");
        replySelection(previous, 0);
        api.ensureSelected(owner, "Fixture");
        assertTrue(expected.isEmpty());
    }

    @Test
    public void keepsTheSelectedAccountEvenIfAnotherSlotIsMarkedActive() throws IOException {
        reply("GET", "User/" + owner, null, 200, user(previous));
        reply("GET", "Account?user_id=" + owner, null, 200,
                "[" + account(previous, owner, 3, 2, false) + "," + account(replacement, owner, 0, 0, true) + "]");
        api.ensureSelected(owner, "Fixture");
        assertTrue(expected.isEmpty());
    }

    @Test
    public void refusesSelectionFromAnotherUser() {
        reply("GET", "User/" + owner, null, 200, user(null));
        reply("GET", "Account?user_id=" + owner, null, 200,
                "[" + account(previous, UUID.randomUUID(), 0, 0, true) + "]");
        assertThrows(IOException.class, () -> api.ensureSelected(owner, "Fixture"));
        assertTrue(expected.isEmpty());
    }

    @Test
    public void cloneCarriesTheExactConfirmedAccountAndVerifiesReceipt() throws IOException {
        reply("POST", "Account/" + source + "/clone", """
                {"createdBy":"%s","targetUserId":"%s","targetSlotIndex":4,
                    "overwrite":true,"expectedTargetAccountId":"%s"}
                """.formatted(owner, owner, previous), 201,
                """
                {"account":%s,"replacedAccountId":"%s"}
                """.formatted(account(replacement, owner, 4, 0, true), previous));
        var cloned = api.clone(new AccountManagementApi.Account(source, owner, "Fixture", 1, 0, false),
                owner, 4, previous, owner);
        assertEquals(replacement, cloned.id());
        assertTrue(expected.isEmpty());
    }

    @Test
    public void modeAndConsoleDeleteUseTheExistingMutationPayloads() throws IOException {
        var target = new AccountManagementApi.Account(previous, owner, "Fixture", 4, 0, true);
        reply("PUT", "Account/" + previous, """
                {"mode":2,"updatedBy":"%s"}
                """.formatted(owner), 200, account(previous, owner, 4, 2, true));
        assertEquals(2, api.mode(target, 2, owner).mode());
        reply("PUT", "Account/" + previous, """
                {"mode":0,"updatedBy":"%s"}
                """.formatted(owner), 200, account(previous, owner, 4, 0, true));
        assertEquals(0, api.mode(target, 0, owner).mode());
        reply("DELETE", "Account/" + previous, """
                {"deletedBy":"%s"}
                """.formatted(AccountManagementApi.SYSTEM_USER), 200, """
                {"deletedAccountId":"%s","userId":"%s","deletedSlotIndex":4,
                    "selectedAccountId":"%s","createdReplacement":false}
                """.formatted(previous, owner, replacement));
        assertEquals(replacement, api.delete(target, AccountManagementApi.SYSTEM_USER).selectedAccount());
        assertTrue(expected.isEmpty());
    }

    private void replySelection(UUID account, int slot) {
        reply("PUT", "Account/" + account, """
                {"updatedBy":"%s","isActive":true}
                """.formatted(AccountManagementApi.SYSTEM_USER), 200, account(account, owner, slot, 0, true));
    }

    private void reply(String method, String path, String payload, int status, String response) {
        expected.addLast(new Exchange(method, "/api/" + path, payload, status, response));
    }

    private String user(UUID selected) {
        var result = new JsonObject();
        result.addProperty("uuid", owner.toString());
        result.addProperty("mcid", "Fixture");
        result.addProperty("isDeleted", false);
        if (selected != null) result.addProperty("accountId", selected.toString());
        return result.toString();
    }

    private static String account(UUID id, UUID owner, int slot, int mode, boolean active) {
        return """
                {"uuid":"%s","userId":"%s","accountName":"Fixture","slotIndex":%d,
                    "mode":%d,"isActive":%b,"isDeleted":false}
                """.formatted(id, owner, slot, mode, active);
    }
}
