package dev.astralrecord.dev2.feature.gathering;

import dev.astralrecord.dev2.feature.challenge.ChallengeLoot;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class GatheringRewardSettlementTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void droppedAcknowledgmentDoesNotGrantTwiceAfterRestart() throws Exception {
        var folder = temp.newFolder().toPath();
        var journal = new GatheringRewardJournal(folder);
        var mock = new MockBackend();
        var session = new GatheringRewardSettlement(journal, mock);
        var intent = intent();
        assertEquals(GatheringRewardSettlement.State.PENDING, session.first(intent, () -> true));
        assertEquals(1, mock.submissions);
        assertEquals(List.of(intent), journal.pending());
        var guide = new GatheringRewardJournal.GuideNotice(intent.award().operation(), intent.award().account(), "herbs");
        assertTrue(journal.pendingGuide(guide.account()).isEmpty());
        assertFalse(journal.acknowledgeGuide(guide));
        var reloaded = new GatheringRewardJournal(folder);
        var restarted = new GatheringRewardSettlement(reloaded, mock);
        assertEquals(GatheringRewardSettlement.State.PENDING, restarted.first(intent, () -> true));
        assertEquals(1, mock.submissions);
        mock.receiptVisible = true;
        assertEquals(GatheringRewardSettlement.State.CONFIRMED, restarted.reconcile(intent));
        assertEquals(GatheringRewardSettlement.State.CONFIRMED, restarted.first(intent, () -> true));
        assertEquals(1, mock.submissions);
        assertTrue(reloaded.pending().isEmpty());
        var restartedGuide = new GatheringRewardJournal(folder);
        assertEquals(List.of(guide), restartedGuide.pendingGuide(guide.account()));
        assertTrue(restartedGuide.pendingGuide(UUID.randomUUID()).isEmpty());
        assertFalse(restartedGuide.acknowledgeGuide(new GatheringRewardJournal.GuideNotice(
                guide.operation(), guide.account(), "wrong-site")));
        assertTrue(restartedGuide.acknowledgeGuide(guide));
        assertFalse(restartedGuide.acknowledgeGuide(guide));
        assertTrue(new GatheringRewardJournal(folder).pendingGuide(guide.account()).isEmpty());
        var altered = new GatheringRewardJournal.Intent(intent.event(), "another-resource", intent.guideTargetId(), 100, intent.award());
        assertThrows(IOException.class, () -> restarted.first(altered, () -> true));
    }

    @Test public void expiredAuthorityStopsWritesAndWrongAccountCannotClearPending() throws Exception {
        var journal = new GatheringRewardJournal(temp.newFolder().toPath());
        var mock = new MockBackend();
        var session = new GatheringRewardSettlement(journal, mock);
        var intent = intent();
        var checks = new AtomicInteger();
        assertEquals(GatheringRewardSettlement.State.INELIGIBLE, session.first(intent, () -> checks.getAndIncrement() == 0));
        assertEquals(0, mock.submissions);
        assertFalse(journal.confirm(new GatheringRewardJournal.Receipt(intent.award().operation(), UUID.randomUUID(), true)));
        assertEquals(GatheringRewardSettlement.State.PENDING, session.first(intent, () -> true));
        assertEquals(0, mock.submissions);
        assertEquals(List.of(intent), journal.pending());
    }

    @Test public void confirmedHarvestUpdatesOnlyItsSpawnerGuideAndSurvivesLostGuideAck() throws Exception {
        var path = temp.newFolder().toPath();
        var journal = new GatheringRewardJournal(path);
        var intent = intent();
        var owner = intent.award().account();
        var guide = new dev.astralrecord.dev2.feature.guide.GatheringGuideFixture(owner, intent.award().player());
        var delivery = new GatheringGuideDelivery(journal);
        assertTrue(journal.stage(intent));
        assertEquals(0, delivery.deliver(owner, () -> true, guide::apply));
        assertEquals(0, guide.writes());
        assertTrue(journal.confirm(new GatheringRewardJournal.Receipt(intent.award().operation(), owner, true)));
        assertFalse(guide.apply(owner, new dev.astralrecord.dev2.feature.guide.GuideService.Signal(
                "GATHERING_COMPLETED", intent.resource()), () -> true));
        assertEquals(0, delivery.deliver(UUID.randomUUID(), () -> true, guide::apply));
        assertEquals(0, delivery.deliver(owner, () -> false, guide::apply));
        assertEquals(0, guide.writes());

        assertThrows(IOException.class, () -> delivery.deliver(owner, () -> true, (account, signal, active) -> {
            assertTrue(guide.apply(account, signal, active));
            throw new IOException("Guide response lost after save");
        }));
        assertEquals(1, guide.writes());
        var restarted = new GatheringGuideDelivery(new GatheringRewardJournal(path));
        assertEquals(1, restarted.deliver(owner, () -> true, guide::apply));
        assertEquals(1, guide.writes());
        assertEquals(0, restarted.deliver(owner, () -> true, guide::apply));
    }

    private static GatheringRewardJournal.Intent intent() {
        return new GatheringRewardJournal.Intent(UUID.randomUUID(), "glimmercap", "herbs", 123,
                new GatheringRewardPlan.Award(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        3, UUID.randomUUID(), List.of(new ChallengeLoot.Reward("10a00004", 3, 100d)), 7, 2, true));
    }

    private static final class MockBackend implements GatheringRewardSettlement.Backend {
        boolean receiptVisible;
        int submissions;
        GatheringRewardJournal.Receipt saved;

        @Override public GatheringRewardJournal.Receipt submit(GatheringRewardJournal.Intent intent) throws IOException {
            submissions++;
            saved = new GatheringRewardJournal.Receipt(intent.award().operation(), intent.award().account(), true);
            throw new IOException("Test fixture lost acknowledgment after applying the operation");
        }

        @Override public GatheringRewardJournal.Receipt receipt(UUID owner, UUID operation) {
            return receiptVisible ? saved : null;
        }
    }
}
