package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.core.ChallengeJournal.Event;
import dev.astralrecord.dev2.core.ChallengeJournal.Stage;
import dev.astralrecord.dev2.core.ChallengeSettlement.Outcome;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import dev.astralrecord.dev2.feature.quest.service.QuestService.RewardUnavailable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ChallengeSettlementTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void availableSpaceSettlesTheFullReward() throws Exception {
        var journal = journal();
        var event = event(List.of(new Reward("material", 3)));
        var rewards = new RecordedRewards(journal, event);
        journal.append(event);

        assertEquals(Outcome.SETTLED, ChallengeSettlement.settle(journal, event, rewards));
        assertEquals(List.of(new Call("full", event, Stage.FULL)), rewards.calls);
        assertTrue(pending(journal, event).isEmpty());
    }

    @Test public void fullBagSavesProgressOnceAndRetriesOnlyItemsUntilSpaceIsAvailable() throws Exception {
        var journal = journal();
        var event = event(List.of(new Reward("material", 3)));
        var rewards = new RecordedRewards(journal, event);
        var progress = new Event(ChallengeSettlement.progressOperation(event), event.owner(), event.account(),
                event.createdAt(), event.subject(), event.category(), event.experience(), List.of(), event.gold());
        var items = new Event(ChallengeSettlement.itemsOperation(event), event.owner(), event.account(),
                event.createdAt(), event.subject(), event.category(), 0, event.drops(), 0);
        assertNotEquals(event.operation(), progress.operation());
        assertNotEquals(event.operation(), items.operation());
        assertNotEquals(progress.operation(), items.operation());
        rewards.bagFull = true;
        journal.append(event);

        assertEquals(Outcome.ITEMS_WAITING, ChallengeSettlement.settle(journal, event, rewards));
        var itemsPending = event.withStage(Stage.ITEMS);
        assertEquals(List.of(itemsPending), pending(journal, event));
        var initialCalls = List.of(new Call("full", event, Stage.FULL), new Call("progress", progress, Stage.SPLIT),
                new Call("items", items, Stage.ITEMS));
        assertEquals(initialCalls, rewards.calls);

        var reconnect = journal();
        assertEquals(Outcome.ITEMS_WAITING, ChallengeSettlement.settle(reconnect, pending(reconnect, event).getFirst(), rewards));
        assertEquals(List.of(itemsPending), pending(reconnect, event));
        assertEquals(List.of(new Call("items", items, Stage.ITEMS)), rewards.calls.subList(3, rewards.calls.size()));

        rewards.bagFull = false;
        assertEquals(Outcome.SETTLED, ChallengeSettlement.settle(reconnect, pending(reconnect, event).getFirst(), rewards));
        assertEquals(List.of(new Call("items", items, Stage.ITEMS)), rewards.calls.subList(4, rewards.calls.size()));
        assertTrue(pending(reconnect, event).isEmpty());
    }

    @Test public void splitAfterInterruptedProgressUsesTheSameOperationWithoutSavingFullReward() throws Exception {
        var journal = journal();
        var event = event(List.of(new Reward("material", 3)));
        var rewards = new RecordedRewards(journal, event);
        journal.append(event);
        var progress = ChallengeSettlement.progressPart(event);
        journal.advance(event, Stage.SPLIT);

        var reconnect = journal();
        assertEquals(Outcome.SETTLED, ChallengeSettlement.settle(reconnect, pending(reconnect, event).getFirst(), rewards));
        assertEquals(List.of(new Call("progress", progress, Stage.SPLIT),
                new Call("items", ChallengeSettlement.itemsPart(event), Stage.ITEMS)), rewards.calls);
        assertTrue(pending(reconnect, event).isEmpty());
    }

    @Test public void fullBagWithoutDropsKeepsTheFullStage() throws Exception {
        var journal = journal();
        var event = event(List.of());
        var rewards = new RecordedRewards(journal, event);
        rewards.bagFull = true;
        rewards.progressNeedsSpace = true;
        journal.append(event);

        assertEquals(Outcome.WAITING, ChallengeSettlement.settle(journal, event, rewards));
        assertEquals(List.of(new Call("full", event, Stage.FULL)), rewards.calls);
        assertEquals(List.of(event), pending(journal, event));
    }

    @Test public void progressThatNeedsBagSpaceKeepsTheSplitStage() throws Exception {
        var journal = journal();
        var event = event(List.of(new Reward("material", 3)));
        var rewards = new RecordedRewards(journal, event);
        rewards.bagFull = true;
        rewards.progressNeedsSpace = true;
        journal.append(event);

        assertEquals(Outcome.WAITING, ChallengeSettlement.settle(journal, event, rewards));
        assertEquals(List.of(event.withStage(Stage.SPLIT)), pending(journal, event));
        assertEquals(List.of(new Call("full", event, Stage.FULL),
                new Call("progress", ChallengeSettlement.progressPart(event), Stage.SPLIT)), rewards.calls);
    }

    @Test public void errorsOtherThanNoSpacePropagateWithoutAdvancingTheStage() throws Exception {
        var journal = journal();
        var event = event(List.of(new Reward("material", 3)));
        var rewards = new RecordedRewards(journal, event);
        journal.append(event);

        for (var failure : List.of(new IOException("network"), new RewardUnavailable("reward_pending"))) {
            rewards.failure = failure;
            assertSame(failure, assertThrows(IOException.class, () -> ChallengeSettlement.settle(journal, event, rewards)));
            assertEquals(List.of(event), pending(journal, event));
        }
    }

    private ChallengeJournal journal() {
        return new ChallengeJournal(folder.getRoot().toPath());
    }

    private static Event event(List<Reward> drops) {
        return new Event(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "mob", "ENEMY", 90, drops, 44);
    }

    private static List<Event> pending(ChallengeJournal journal, Event event) throws IOException {
        return journal.pending(event.owner(), event.account());
    }

    private record Call(String step, Event event, Stage storedStage) {}

    private static final class RecordedRewards implements ChallengeSettlement.Rewards {
        final List<Call> calls = new ArrayList<>();
        final ChallengeJournal journal;
        final Event original;
        boolean bagFull;
        boolean progressNeedsSpace;
        IOException failure;

        RecordedRewards(ChallengeJournal journal, Event original) {
            this.journal = journal;
            this.original = original;
        }

        @Override public void full(Event event) throws IOException {
            save("full", event, !event.drops().isEmpty() || progressNeedsSpace);
        }

        @Override public void progress(Event event) throws IOException {
            save("progress", event, progressNeedsSpace);
        }

        @Override public void items(Event event) throws IOException {
            save("items", event, !event.drops().isEmpty());
        }

        private void save(String step, Event event, boolean needsSpace) throws IOException {
            calls.add(new Call(step, event, pending(journal, original).getFirst().stage()));
            if (failure != null) throw failure;
            if (bagFull && needsSpace) throw new RewardUnavailable("reward_no_space");
        }
    }
}
