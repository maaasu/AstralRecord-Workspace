package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;
import static dev.astralrecord.dev2.core.WebPaidPurchasePoller.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.Test;

public class WebPaidPurchasePollerTest {
    private final Fake host = new Fake();
    private final UUID account = UUID.randomUUID();
    private final Actor first = actor("game", account, 1);

    @Test public void limitsWorkAndNeverStartsDuplicateOrNonCanonicalAccounts() {
        var second = actor("GAME", UUID.randomUUID(), 1);
        var other = actor("build", UUID.randomUUID(), 1);
        host.current.put(account, first);
        host.current.put(second.account(), second);
        host.current.put(other.account(), other);
        try (var poller = new WebPaidPurchasePoller(host, "game", 1, 3)) {
            poller.poll(List.of(first, first, other, second));
            poller.poll(List.of(first, other, second));
            assertEquals(List.of(second), host.queries);
            host.queryReply.complete(List.of(new Pending(UUID.randomUUID(), account))); // wrong owner
            poller.poll(List.of(first, other, second));
            assertEquals(List.of(second, first), host.queries);
            assertTrue(host.attempts.isEmpty());
        }
    }

    @Test public void delayedQueryDoesNotStartWriteOnNewCharacterGeneration() {
        var switched = actor("game", account, 2);
        host.current.put(account, first);
        try (var poller = new WebPaidPurchasePoller(host, "game", 2, 3)) {
            poller.poll(List.of(first));
            host.current.put(account, switched);
            host.queryReply.complete(List.of(new Pending(UUID.randomUUID(), account)));
            poller.poll(List.of(switched));
            assertTrue(host.attempts.isEmpty());
            poller.poll(List.of(switched));
            assertEquals(List.of(first, switched), host.queries);
        }
    }

    @Test public void uncertainRecoveryRetainsOperationAcrossReconnectWithoutOldUiOrNewDebit() {
        var reconnect = actor("game", account, 2);
        var op = new Pending(UUID.randomUUID(), account);
        host.current.put(account, first);
        try (var poller = new WebPaidPurchasePoller(host, "game", 2, 3)) {
            poller.poll(List.of(first));
            host.queryReply.complete(List.of(op));
            poller.poll(List.of(first));
            assertEquals(List.of(new Attempt(first, op, false)), host.attempts);
            host.completion.completeExceptionally(new IllegalStateException("lost response"));
            host.current.clear();
            poller.poll(List.of());
            assertEquals(1, host.attempts.size());
            host.current.put(account, reconnect);
            poller.poll(List.of(reconnect));
            assertEquals(new Attempt(reconnect, op, true), host.attempts.get(1));
            host.completion.complete(Outcome.NOT_SENT); // already ambiguous; do not drop it
            poller.poll(List.of(reconnect));
            assertEquals(new Attempt(reconnect, op, true), host.attempts.get(2));
            host.completion.complete(Outcome.COMPLETED); // host already reconciled inventory+wallet+cursor
            host.current.clear();
            poller.poll(List.of());
            assertTrue(host.notifications.isEmpty());
            assertEquals(List.of(first), host.queries);
        }
    }

    @Test public void persistedAmbiguityRestoresBeforeNewPendingReads() {
        host.current.put(account, first);
        var op = new Pending(UUID.randomUUID(), account);
        try (var poller = new WebPaidPurchasePoller(host, "game", 1, 1)) {
            assertTrue(poller.restore(op));
            assertTrue(poller.restore(op));
            assertFalse(poller.restore(new Pending(UUID.randomUUID(), account)));
            poller.poll(List.of(first));
            assertEquals(List.of(new Attempt(first, op, true)), host.attempts);
            assertTrue(host.queries.isEmpty());
            host.completion.complete(Outcome.COMPLETED);
            poller.poll(List.of(first));
            assertEquals(List.of(Outcome.COMPLETED), host.notifications);
        }
    }

    @Test public void closureStopsPollingAndDoesNotTryToCancelTheHostSettlement() {
        host.current.put(account, first);
        var poller = new WebPaidPurchasePoller(host, "game", 1, 1);
        poller.poll(List.of(first));
        host.queryReply.complete(List.of(new Pending(UUID.randomUUID(), account)));
        poller.poll(List.of(first));
        poller.close();
        assertFalse(host.completion.isCancelled());
        host.completion.complete(Outcome.COMPLETED);
        poller.poll(List.of(first));
        assertTrue(host.notifications.isEmpty());
        assertEquals(1, host.attempts.size());
    }

    private static Actor actor(String server, UUID account, long generation) {
        return new Actor(server, UUID.randomUUID(), account, UUID.randomUUID(), UUID.randomUUID(), generation);
    }
    private record Attempt(Actor actor, Pending pending, boolean recovering) {}
    private static final class Fake implements Host {
        final Map<UUID, Actor> current = new HashMap<>();
        final List<Actor> queries = new ArrayList<>();
        final List<Attempt> attempts = new ArrayList<>();
        final List<Outcome> notifications = new ArrayList<>();
        CompletableFuture<List<Pending>> queryReply;
        CompletableFuture<Outcome> completion;
        @Override public boolean current(Actor actor) { return actor.equals(current.get(actor.account())); }
        @Override public CompletableFuture<List<Pending>> query(Actor actor) {
            queries.add(actor);
            return queryReply = new CompletableFuture<>();
        }
        @Override public CompletableFuture<Outcome> settle(Actor actor, Pending operation, boolean recovering) {
            attempts.add(new Attempt(actor, operation, recovering));
            return completion = new CompletableFuture<>();
        }
        @Override public void notify(Actor actor, Pending operation, Outcome outcome) { notifications.add(outcome); }
    }
}
