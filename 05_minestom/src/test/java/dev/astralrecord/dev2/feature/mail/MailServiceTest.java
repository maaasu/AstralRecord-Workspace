package dev.astralrecord.dev2.feature.mail;

import static dev.astralrecord.dev2.feature.mail.MailService.Filter.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class MailServiceTest {
    private final UUID account = UUID.randomUUID();
    private final UUID otherAccount = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final MailTestApi api = new MailTestApi();
    private final MailService service = new MailService(api);

    @Test
    public void receiveOnReadDefaultsToTrueAndRejectsNonBooleanValues() throws IOException {
        var row = api.deliver(account, "mail", false);
        row.remove("receiveOnRead");
        assertTrue(service.load(account, ALL).entries().getFirst().receiveOnRead());
        row.addProperty("receiveOnRead", false);
        assertFalse(service.load(account, ALL).entries().getFirst().receiveOnRead());
        row.addProperty("receiveOnRead", "true");
        assertThrows(IOException.class, () -> service.load(account, ALL));
    }

    @Test
    public void claimRewardsRequireEveryEntryToHaveTheCorrectTypes() throws IOException {
        var row = api.deliver(account, "mail", false);
        var instance = UUID.randomUUID();
        var rewards = JsonParser.parseString("""
                [{"itemId":"ore","category":"consumable","amount":2},
                 {"itemId":"pet","category":"pet","amount":1,"instanceId":"%s"},
                 {"itemId":"coin","category":"CURRENCY","amount":0,"instanceId":null}]
                """.formatted(instance)).getAsJsonArray();
        row.add("rewards", rewards);
        assertEquals(List.of(new MailService.ClaimReward("ore", "consumable", 2, null),
                new MailService.ClaimReward("pet", "pet", 1, instance),
                new MailService.ClaimReward("coin", "CURRENCY", 0, null)),
                service.load(account, ALL).entries().getFirst().claimRewards().orElseThrow());

        String valid = """
                {"itemId":"ore","category":"consumable","amount":2}
                """;
        for (String invalid : List.of("null", "{}", valid.replace("\"ore\"", "\" \""),
                valid.replace("\"consumable\"", "false"), valid.replace(":2", ":2.5"),
                valid.replace(":2", ":2147483648"), valid.replace(":2", ":\"2\""),
                valid.replace("}", ",\"instanceId\":\"1-1-1-1-1\"}"),
                valid.replace("}", ",\"instanceId\":7}"))) {
            row.add("rewards", JsonParser.parseString("[" + valid + "," + invalid + "]"));
            var entry = service.load(account, ALL).entries().getFirst();
            assertTrue(invalid, entry.claimRewards().isEmpty());
            assertTrue(entry.rewards().contains(new MailService.Reward("ore", 2)));
            assertTrue(entry.protectedAttachment());
        }
    }

    @Test
    public void emptyAndFilteredListsUseTheApiOrder() throws IOException {
        assertEquals(0, api.unreadCount(account));
        assertTrue(service.load(account, ALL).entries().isEmpty());
        api.deliver(account, "unread-z", false);
        api.deliver(account, "unread-a", false);
        api.deliver(account, "read", true);
        assertEquals(List.of("unread-z", "unread-a", "read"), ids(service.load(account, ALL)));
        assertEquals(List.of("unread-z", "unread-a"), ids(service.load(account, UNREAD)));
        assertEquals(List.of("read"), ids(service.load(account, READ)));
    }

    @Test
    public void rejoiningReadsPersistedCountAndReadingAgainDoesNotWrite() throws IOException {
        api.deliver(account, "text", false).addProperty("receiveOnRead", true);
        api.deliver(account, "already-read", true);
        api.deliver(otherAccount, "other-mail", false);
        assertEquals(1, api.unreadCount(account));
        var first = service.load(account, UNREAD);
        var opened = readShown(service, first, first.entries().getFirst());
        assertTrue(opened.entry().read());
        assertFalse(opened.readFailed());
        assertEquals(1, api.writes.size());
        var body = api.writes.getFirst();
        assertEquals(account.toString(), body.get("accountId").getAsString());
        assertEquals(user.toString(), body.get("updatedBy").getAsString());
        assertEquals(0, api.unreadCount(account)); // login 側と同じ件数エンドポイントを再取得。
        assertEquals(1, api.unreadCount(otherAccount));
        var rejoined = new MailService(api);
        var read = rejoined.load(account, READ);
        assertTrue(readShown(rejoined, read, read.entries().getFirst()).entry().read());
        assertEquals(1, api.writes.size());
    }

    @Test
    public void changedCharacterOrUnavailableMailCannotExposeBodyOrWrite() throws IOException {
        api.deliver(account, "A", false);
        api.deliver(otherAccount, "B", false);
        var inbox = service.load(account, ALL);
        var selection = inbox.entries().getFirst();
        assertNull(service.findVisible(inbox, selection, otherAccount, () -> true));
        assertFalse(api.paths.contains("GET mail?account_id=" + otherAccount + "&filter=all"));
        api.mailbox.get(account).getFirst().addProperty("isDeleted", true);
        assertNull(service.findVisible(inbox, selection, account, () -> true));
        api.mailbox.get(account).clear(); // 期限切れの行は API の一覧から消える。
        assertNull(service.findVisible(inbox, selection, account, () -> true));
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void mailOutsideTheDisplayedInboxIsRejectedBeforeReload() throws IOException {
        api.deliver(account, "visible", false);
        api.deliver(account, "filtered-out", true);
        var inbox = service.load(account, UNREAD);
        var outsideInbox = service.load(account, READ).entries().getFirst();
        int before = api.paths.size();
        assertNull(service.findVisible(inbox, outsideInbox, account, () -> true));
        assertEquals(before, api.paths.size());
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void disconnectionDuringLookupStopsTheWrite() throws IOException {
        api.deliver(account, "old", false);
        var inbox = service.load(account, ALL);
        var current = new AtomicBoolean(true);
        api.afterGet = () -> current.set(false);
        assertNull(service.findVisible(inbox, inbox.entries().getFirst(), account, current::get));
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void itemAndWebCurrencyAttachmentsStayUnreadEvenWhenRewardsAreHidden() throws IOException {
        var item = api.deliver(account, "item", false);
        item.addProperty("receiveOnRead", true);
        item.getAsJsonArray("rewards").add("reward");
        api.deliver(account, "claimable", false).addProperty("canClaimCurrency", true);
        api.deliver(account, "currency-claimed", false).addProperty("currencyClaimed", true);
        var inbox = service.load(account, ALL);
        for (var entry : inbox.entries()) {
            var detail = readShown(service, inbox, entry);
            assertEquals(entry.body(), detail.entry().body());
            assertFalse(detail.entry().read());
            assertFalse(detail.readFailed());
        }
        assertTrue(api.writes.isEmpty());
        assertEquals(3, api.unreadCount(account));
    }

    @Test
    public void failedPutLeavesUnreadAndCanRetry() throws IOException {
        api.deliver(account, "mail", false);
        var inbox = service.load(account, ALL);
        api.failPut = true;
        var failed = readShown(service, inbox, inbox.entries().getFirst());
        assertTrue(failed.readFailed());
        assertFalse(failed.entry().read());
        assertEquals(1, api.unreadCount(account));
        api.failPut = false;
        assertTrue(readShown(service, inbox, inbox.entries().getFirst()).entry().read());
        assertEquals(0, api.unreadCount(account));
    }

    @Test
    public void unknownPutOutcomeIsRecoveredThroughTheNextFreshList() throws IOException {
        api.deliver(account, "mail", false);
        var inbox = service.load(account, ALL);
        api.losePutAck = true;
        var failed = readShown(service, inbox, inbox.entries().getFirst());
        assertTrue(failed.readFailed());
        assertFalse(failed.entry().read());
        assertTrue(readShown(service, inbox, inbox.entries().getFirst()).entry().read());
        assertEquals(1, api.writes.size());
    }

    @Test
    public void unconfirmedOrDeletedAckDoesNotConfirmRead() throws IOException {
        api.deliver(account, "mail", false);
        var inbox = service.load(account, ALL);
        var entry = inbox.entries().getFirst();
        var deleted = new AtomicBoolean();
        var unconfirmed = new MailService((method, path, body) -> {
            if (method.equals("GET")) return api.request(method, path, body);
            var ack = new JsonObject();
            ack.addProperty("id", entry.id());
            ack.addProperty("isDeleted", deleted.get());
            ack.addProperty("isRead", false);
            return ack;
        });
        var failed = readShown(unconfirmed, inbox, entry);
        assertTrue(failed.readFailed());
        assertFalse(failed.entry().read());
        deleted.set(true);
        assertNull(readShown(unconfirmed, inbox, entry));
    }

    @Test
    public void failedFreshListDoesNotFallBackToCachedBody() throws IOException {
        api.deliver(account, "mail", false);
        var inbox = service.load(account, ALL);
        api.failGet = true;
        assertThrows(IOException.class,
                () -> readShown(service, inbox, inbox.entries().getFirst()));
        assertTrue(api.writes.isEmpty());
    }

    private MailService.Detail readShown(MailService mail, MailService.Inbox inbox, MailService.Entry selected)
            throws IOException {
        var entry = mail.findVisible(inbox, selected, account, () -> true);
        assertNotNull(entry);
        return mail.markVisibleRead(entry, user, () -> true);
    }

    private static List<String> ids(MailService.Inbox inbox) {
        return inbox.entries().stream().map(MailService.Entry::id).toList();
    }
}
