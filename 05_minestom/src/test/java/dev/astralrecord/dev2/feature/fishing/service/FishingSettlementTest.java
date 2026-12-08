package dev.astralrecord.dev2.feature.fishing.service;

import static dev.astralrecord.dev2.feature.fishing.service.FishingSettlement.State.*;
import static org.junit.Assert.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class FishingSettlementTest {
    private final FishingSettlement.Intent intent = new FishingSettlement.Intent(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "10a00097", 1);
    private final MemoryJournal journal = new MemoryJournal();
    private final Receiver receiver = new Receiver();
    private FishingSettlement service() { return new FishingSettlement(journal, receiver); }

    private static final class MemoryJournal implements FishingSettlement.Journal {
        private final Map<UUID, FishingSettlement.Entry> stored = new HashMap<>();
        @Override public synchronized FishingSettlement.Entry findOrCreate(FishingSettlement.Intent intent) {
            return stored.computeIfAbsent(intent.operation(), id -> new FishingSettlement.Entry(intent, NEW, null));
        }
        @Override public synchronized boolean replace(FishingSettlement.Entry old, FishingSettlement.Entry next) {
            return stored.replace(old.intent().operation(), old, next);
        }
    }

    private class Receiver implements FishingSettlement.Transport {
        int posts;
        IOException failure;
        FishingSettlement.Reply reply = new FishingSettlement.Reply(false, null);
        FishingReceipt found;
        CountDownLatch submitted, permit;
        @Override public FishingSettlement.Reply submit(FishingSettlement.Intent sent) throws IOException {
            posts++;
            assertEquals(PENDING, journal.findOrCreate(sent).state());
            if (submitted != null) {
                submitted.countDown();
                try { assertTrue(permit.await(3, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
            }
            if (failure != null) throw failure;
            return reply;
        }
        @Override public FishingReceipt find(FishingSettlement.Intent searched) { return found; }
    }

    private FishingReceipt receipt(UUID op, String item, long accepted, long discarded) {
        return new FishingReceipt(op, Map.of(item, accepted), Map.of(item, discarded), 4, accepted > 0);
    }

    @Test public void lostReplyAndRepeatedNotFoundAcrossServiceRestartNeverResubmitsUnderAnyLease() throws Exception {
        receiver.failure = new IOException("応答切断");
        assertThrows(IOException.class, () -> service().advance(intent, intent.lease()));
        assertEquals(PENDING, service().advance(intent, intent.lease()).state());
        assertEquals(PENDING, service().advance(intent, UUID.randomUUID()).state());
        assertEquals(1, receiver.posts);
        receiver.found = receipt(intent.operation(), intent.item(), 1, 0);
        assertEquals(SAVED, service().advance(intent, UUID.randomUUID()).state());
        receiver.found = null;
        assertEquals(SAVED, service().advance(intent, null).state());
        assertEquals(1, receiver.posts);
    }

    @Test public void incompatibleReceiptCannotClosePendingIntent() throws Exception {
        assertEquals(PENDING, service().advance(intent, intent.lease()).state());
        receiver.found = receipt(UUID.randomUUID(), intent.item(), 1, 0);
        assertThrows(IOException.class, () -> service().advance(intent, intent.lease()));
        receiver.found = receipt(intent.operation(), "unrelated", 1, 0);
        assertThrows(IOException.class, () -> service().advance(intent, intent.lease()));
        receiver.found = receipt(intent.operation(), intent.item(), 1, 1);
        assertThrows(IOException.class, () -> service().advance(intent, intent.lease()));
        receiver.found = receipt(intent.operation(), intent.item(), 0, 1);
        assertEquals(SAVED, service().advance(intent, intent.lease()).state());
        assertEquals(1, receiver.posts);
    }

    @Test public void staleLeaseCannotSendNewIntentAndOnlyNotSubmittedCanRejectIt() throws Exception {
        assertEquals(NEW, service().advance(intent, UUID.randomUUID()).state());
        assertEquals(0, receiver.posts);
        receiver.reply = new FishingSettlement.Reply(true, null);
        assertEquals(REJECTED, service().advance(intent, intent.lease()).state());
        assertEquals(REJECTED, service().advance(intent, intent.lease()).state());
        assertEquals(1, receiver.posts);
    }

    @Test public void operationIdCannotBeReusedForDifferentCatch() throws Exception {
        service().advance(intent, intent.lease());
        var other = new FishingSettlement.Intent(intent.operation(), intent.account(), intent.lease(), intent.item(), 2);
        assertThrows(IOException.class, () -> service().advance(other, intent.lease()));
        assertEquals(1, receiver.posts);
    }

    @Test public void simultaneousCallsSubmitOnlyOnce() throws Exception {
        receiver.submitted = new CountDownLatch(1);
        receiver.permit = new CountDownLatch(1);
        receiver.reply = new FishingSettlement.Reply(false, receipt(intent.operation(), intent.item(), 1, 0));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> service().advance(intent, intent.lease()));
            try {
                assertTrue(receiver.submitted.await(3, TimeUnit.SECONDS));
                assertEquals(PENDING, service().advance(intent, intent.lease()).state());
            } finally {
                receiver.permit.countDown();
            }
            assertEquals(SAVED, first.get(3, TimeUnit.SECONDS).state());
        }
        assertEquals(1, receiver.posts);
    }
}
