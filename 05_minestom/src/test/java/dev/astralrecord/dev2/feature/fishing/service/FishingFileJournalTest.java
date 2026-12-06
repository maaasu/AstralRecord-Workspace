package dev.astralrecord.dev2.feature.fishing.service;

import static dev.astralrecord.dev2.feature.fishing.service.FishingSettlement.State.*;
import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FishingFileJournalTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();
    private final FishingSettlement.Intent intent = new FishingSettlement.Intent(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "10a00097", 1);

    @Test public void newJournalInstanceReadsPendingFromDiskAndDoesNotSubmitAgain() throws Exception {
        Path root = files.newFolder().toPath();
        var posts = new AtomicInteger();
        var reply = new FishingReceipt(intent.operation(), Map.of(intent.item(), 1L), Map.of(), 2, true);
        var current = new java.util.concurrent.atomic.AtomicReference<FishingReceipt>();
        var transport = new FishingSettlement.Transport() {
            @Override public FishingSettlement.Reply submit(FishingSettlement.Intent sent) throws IOException {
                posts.incrementAndGet();
                throw new IOException("接続断");
            }
            @Override public FishingReceipt find(FishingSettlement.Intent searched) { return current.get(); }
        };
        var before = new FishingSettlement(new FishingFileJournal(root), transport);
        assertThrows(IOException.class, () -> before.advance(intent, intent.lease()));
        var after = new FishingSettlement(new FishingFileJournal(root), transport);
        assertEquals(PENDING, after.advance(intent, UUID.randomUUID()).state());
        assertEquals(1, posts.get());
        current.set(reply);
        assertEquals(SAVED, after.advance(intent, null).state());
        current.set(null);
        assertEquals(reply, new FishingSettlement(new FishingFileJournal(root), transport).advance(intent, null).receipt());
        assertEquals(1, posts.get());
    }

    @Test public void restartCanDiscoverAndReconcileOnlyPendingClaimsWithoutKnowingTheirIds() throws Exception {
        Path root = files.newFolder().toPath();
        var before = new FishingFileJournal(root);
        var neverSubmitted = new FishingSettlement.Intent(UUID.randomUUID(), intent.account(), intent.lease(), intent.item(), 1);
        var settled = new FishingSettlement.Intent(UUID.randomUUID(), intent.account(), intent.lease(), intent.item(), 1);
        before.findOrCreate(neverSubmitted);
        assertTrue(before.replace(before.findOrCreate(intent), new FishingSettlement.Entry(intent, PENDING, null)));
        var discarded = new FishingReceipt(settled.operation(), Map.of(), Map.of(settled.item(), 1L), 0, false);
        assertTrue(before.replace(before.findOrCreate(settled), new FishingSettlement.Entry(settled, DISCARDED, discarded)));

        var after = new FishingFileJournal(root);
        var pending = after.pendingIntents();
        assertEquals(List.of(intent), pending);
        var queries = new AtomicInteger();
        var recovery = new FishingSettlement(after, new FishingSettlement.Transport() {
            @Override public FishingSettlement.Reply submit(FishingSettlement.Intent claimed) {
                throw new AssertionError("restart recovery never writes inventory");
            }
            @Override public FishingReceipt find(FishingSettlement.Intent claimed) {
                assertEquals(intent, claimed);
                if (queries.incrementAndGet() == 1) return null;
                return new FishingReceipt(intent.operation(), Map.of(intent.item(), 1L), Map.of(), 2, true);
            }
        });
        assertEquals(NEW, recovery.recover(neverSubmitted).state());
        assertEquals(PENDING, recovery.recover(pending.getFirst()).state());
        assertEquals(List.of(intent), after.pendingIntents());
        assertEquals(SAVED, recovery.recover(pending.getFirst()).state());
        assertTrue(after.pendingIntents().isEmpty());
        assertEquals(2, queries.get());
    }

    @Test public void discoveryDoesNotSilentlySkipDamagedClaimRecords() throws Exception {
        Path root = files.newFolder().toPath();
        Files.writeString(root.resolve(intent.operation() + ".claim.json"), "broken");
        assertThrows(IOException.class, () -> new FishingFileJournal(root).pendingIntents());
    }

    @Test public void damagedEntryIsNotOverwritten() throws Exception {
        Path root = files.newFolder().toPath();
        Path existing = root.resolve(intent.operation() + ".claim.json");
        Files.writeString(existing, "broken");
        var journal = new FishingFileJournal(root);
        assertThrows(IOException.class, () -> journal.findOrCreate(intent));
        assertEquals("broken", Files.readString(existing));
    }

    @Test public void compareAndSetCannotReopenOrReplaceAClaimFromAnotherWorker() throws Exception {
        Path root = files.newFolder().toPath();
        var first = new FishingFileJournal(root);
        var second = new FishingFileJournal(root);
        var initial = first.findOrCreate(intent);
        var sb = second.findOrCreate(intent);
        var pending = new FishingSettlement.Entry(intent, PENDING, null);
        assertTrue(first.replace(initial, pending));
        assertFalse(second.replace(sb, pending));
        assertEquals(pending, second.findOrCreate(intent));
        assertThrows(IOException.class, () -> second.replace(pending, initial));
    }
}
