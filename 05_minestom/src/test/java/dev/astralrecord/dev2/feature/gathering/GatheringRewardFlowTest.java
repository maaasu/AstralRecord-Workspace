package dev.astralrecord.dev2.feature.gathering;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class GatheringRewardFlowTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void onlyCurrentCapturedSessionCanReceiveRewardEvenWhenSamePlayerRejoins() throws Exception {
        var valid = actor();
        var changed = actor();
        var event = new Gatherings.HarvestCompletion(UUID.randomUUID(), "glimmercap", "herbs", 4, 123,
                List.of(valid, changed, valid));
        var rules = GatheringRewardPlan.Drops.parse(JsonParser.parseString("""
                {"exp":5,"items":[{"itemId":"item:10a00004","rate":100,"amount":2}]}
                """).getAsJsonObject(),"glimmercap");
        var calls = new AtomicInteger();
        var journal = new GatheringRewardJournal(folder.newFolder().toPath());
        var backend = new GatheringRewardSettlement.Backend() {
            @Override public GatheringRewardJournal.Receipt submit(GatheringRewardJournal.Intent intent) {
                calls.incrementAndGet();
                return new GatheringRewardJournal.Receipt(intent.award().operation(), intent.award().account(), true);
            }
            @Override public GatheringRewardJournal.Receipt receipt(UUID account, UUID operation) throws IOException {
                throw new AssertionError("Confirmed local receipt should already be known");
            }
        };
        var current = Map.of(valid.player(), active(valid, valid.connection()),
                changed.player(), active(changed, UUID.randomUUID()));
        var flow = new GatheringRewardFlow(new GatheringRewardSettlement(journal, backend), current::get);
        var claims = flow.complete(event, rules, null);
        assertEquals(1, claims.size());
        var accepted = claims.getFirst();
        assertEquals(valid.account(), accepted.intent().award().account());
        assertEquals(valid.equipment(), accepted.intent().award().tool());
        assertEquals(2, accepted.intent().award().items().getFirst().amount());
        assertEquals(GatheringRewardSettlement.State.CONFIRMED, accepted.state());
        assertEquals(claims, flow.complete(event, rules, null));
        var changedRates = new GatheringRewardFlow(new GatheringRewardSettlement(journal, backend),
                id -> valid.player().equals(id) ? new GatheringRewardFlow.Session(id, valid.account(), valid.connection(),
                        valid.generation(), 250, 40, 25, true) : current.get(id));
        assertEquals(claims, changedRates.complete(event, rules, null));
        assertEquals("herbs", journal.read(accepted.intent().award().operation()).guideTargetId());
        var moved = new Gatherings.HarvestCompletion(event.nodeId(), event.gatheringId(), "other-spawner",
                event.level(), event.occurredAt(), event.contributors());
        assertThrows(IOException.class, () -> flow.complete(moved, rules, null));
        assertEquals(1, calls.get());
    }

    @Test public void afkSuppressesPlayerExperienceButNotMaterialsOrGold() throws Exception {
        var actor = actor();
        var event = new Gatherings.HarvestCompletion(UUID.randomUUID(), "glimmercap", "herbs", 4, 123, List.of(actor));
        var rules = GatheringRewardPlan.Drops.parse(JsonParser.parseString("""
                {"exp":5,"money":{"min":20,"max":20},"items":[{"itemId":"item:10a00004","rate":100,"amount":2}]}
                """).getAsJsonObject(), "glimmercap");
        var journal = new GatheringRewardJournal(folder.newFolder().toPath());
        var calls = new AtomicInteger();
        var backend = new GatheringRewardSettlement.Backend() {
            @Override public GatheringRewardJournal.Receipt submit(GatheringRewardJournal.Intent intent) {
                calls.incrementAndGet();
                return new GatheringRewardJournal.Receipt(intent.award().operation(), intent.award().account(), true);
            }
            @Override public GatheringRewardJournal.Receipt receipt(UUID account, UUID operation) {
                throw new AssertionError("Already confirmed");
            }
        };
        var settlement = new GatheringRewardSettlement(journal, backend);
        var flow = new GatheringRewardFlow(settlement, id -> new GatheringRewardFlow.Session(id, actor.account(),
                actor.connection(), actor.generation(), 100, 0, 100, true));
        var claims = flow.complete(event, rules, null);
        var claim = claims.getFirst();
        var award = claim.intent().award();
        assertEquals(GatheringRewardSettlement.State.CONFIRMED, claim.state());
        assertEquals(0, award.experience());
        assertEquals(20, award.money());
        assertEquals(2, award.items().getFirst().amount());
        assertEquals(claims, new GatheringRewardFlow(settlement, id -> active(actor, actor.connection())).complete(event, rules, null));
        assertEquals(1, calls.get());
    }

    private static Gatherings.CapturedContributor actor() {
        return new Gatherings.CapturedContributor(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 3, UUID.randomUUID());
    }

    private static GatheringRewardFlow.Session active(Gatherings.CapturedContributor contributor, UUID conn) {
        return new GatheringRewardFlow.Session(contributor.player(), contributor.account(), conn, contributor.generation(), 100, 0, 100, false);
    }
}
