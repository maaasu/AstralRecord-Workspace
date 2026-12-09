package dev.astralrecord.server.feature.life.gathering;

import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Purely injected isolated runner. Normal gathering preview never constructs it. */
final class GatheringRewardFlow {
    record Session(UUID player, UUID account, UUID connection, long generation, double xpRate, double luck, double dropRate, boolean afk) {
        boolean matches(Gatherings.CapturedContributor actor) {
            return player.equals(actor.player()) && account.equals(actor.account()) && connection.equals(actor.connection())
                    && generation == actor.generation();
        }
    }
    record Claim(GatheringRewardJournal.Intent intent, GatheringRewardSettlement.State state) {}

    private final GatheringRewardSettlement settlement;
    private final Function<UUID, Session> sessions;

    GatheringRewardFlow(GatheringRewardSettlement settlement, Function<UUID, Session> sessions) {
        this.settlement = settlement;
        this.sessions = sessions;
    }

    List<Claim> complete(Gatherings.HarvestCompletion event, GatheringRewardPlan.Drops drops,
                         ChallengeLoot.Table table) throws IOException {
        var result = new ArrayList<Claim>();
        var accounts = new HashSet<UUID>();
        for (var actor : event.contributors()) {
            var session = sessions.apply(actor.player());
            if (session == null || !session.matches(actor) || !accounts.add(actor.account())) continue;
            var operation = GatheringRewardPlan.operation(actor.account(), event.nodeId());
            var intent = settlement.existing(operation);
            if (intent == null) {
                var award = GatheringRewardPlan.freeze(event, actor, drops, table, session.afk() ? 0d : session.xpRate(), session.luck(), session.dropRate());
                intent = new GatheringRewardJournal.Intent(event.nodeId(), event.gatheringId(), event.guideTargetId(), event.occurredAt(), award);
            } else if (!intent.event().equals(event.nodeId()) || !intent.resource().equals(event.gatheringId())
                    || !java.util.Objects.equals(intent.guideTargetId(), event.guideTargetId())
                    || intent.occurredAt() != event.occurredAt() || !intent.award().player().equals(actor.player())
                    || !intent.award().account().equals(actor.account()) || !intent.award().connection().equals(actor.connection())
                    || intent.award().generation() != actor.generation()
                    || !java.util.Objects.equals(intent.award().tool(), actor.equipment())) {
                throw new IOException("Gathering receipt does not match the captured harvest");
            }
            var state = settlement.first(intent, () -> {
                var active = sessions.apply(actor.player());
                return active != null && active.matches(actor);
            });
            result.add(new Claim(intent, state));
        }
        return List.copyOf(result);
    }
}
