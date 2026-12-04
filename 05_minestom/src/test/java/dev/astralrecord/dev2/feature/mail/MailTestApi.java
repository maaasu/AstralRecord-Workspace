package dev.astralrecord.dev2.feature.mail;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class MailTestApi implements MailService.Request {
    final Map<UUID, List<JsonObject>> mailbox = new HashMap<>();
    final List<String> paths = new ArrayList<>();
    final List<JsonObject> writes = new ArrayList<>();
    boolean failPut;
    boolean losePutAck;
    boolean failGet;
    Runnable afterGet = () -> {};

    JsonObject deliver(UUID account, String id, boolean read) {
        var row = new JsonObject();
        row.addProperty("id", id);
        row.addProperty("title", id);
        row.addProperty("body", id + " 本文");
        row.addProperty("icon", "PAPER");
        row.addProperty("publishFrom", "2026-01-01T00:00:00Z");
        row.addProperty("isRead", read);
        row.addProperty("isDeleted", false);
        row.addProperty("receiveOnRead", false);
        row.addProperty("canClaimCurrency", false);
        row.addProperty("currencyClaimed", false);
        row.add("rewards", new JsonArray());
        mailbox.computeIfAbsent(account, ignored -> new ArrayList<>()).add(row);
        return row;
    }

    int unreadCount(UUID account) throws IOException {
        return request("GET", "mail/unread-count?account_id=" + account, null)
                .getAsJsonObject().get("count").getAsInt();
    }

    @Override
    public JsonElement request(String method, String path, JsonObject body) throws IOException {
        paths.add(method + " " + path);
        if (method.equals("PUT")) {
            writes.add(body.deepCopy());
            if (failPut) throw new IOException("更新前に失敗");
            String id = path.substring("mail/".length(), path.length() - "/read".length());
            var deliveries = mailbox.get(UUID.fromString(body.get("accountId").getAsString()));
            var row = deliveries.stream().filter(entry -> entry.get("id").getAsString().equals(id))
                    .findFirst().orElseThrow();
            assertEquals("mail/" + id + "/read", path);
            assertTrue(row.getAsJsonArray("rewards").isEmpty());
            assertFalse(row.get("canClaimCurrency").getAsBoolean());
            assertFalse(row.get("currencyClaimed").getAsBoolean());
            row.addProperty("isRead", true);
            if (losePutAck) throw new IOException("更新後に応答喪失");
            return row.deepCopy();
        }
        assertEquals("GET", method);
        assertNull(body);
        if (failGet) throw new IOException("一覧の取得に失敗");
        String[] query = path.split("account_id=", 2)[1].split("&filter=", 2);
        List<JsonObject> deliveries = mailbox.getOrDefault(UUID.fromString(query[0]), List.of());
        if (path.startsWith("mail/unread-count?")) {
            var count = new JsonObject();
            count.addProperty("count", deliveries.stream().filter(row -> !row.get("isRead").getAsBoolean()).count());
            return count;
        }
        assertTrue(path.startsWith("mail?"));
        var result = new JsonArray();
        for (var row : deliveries) {
            boolean read = row.get("isRead").getAsBoolean();
            if (query[1].equals("all") || query[1].equals(read ? "read" : "unread")) result.add(row.deepCopy());
        }
        afterGet.run();
        return result;
    }
}
