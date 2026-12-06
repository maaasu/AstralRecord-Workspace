package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.ResultMember;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.VictorySummary;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class ChallengeVictoryRankingTest {
    @Test public void ranksEachMetricUsingFixedRosterEvenWhenAmountsTieOrAreMissing() {
        var first = new ResultMember(UUID.randomUUID(), "最初#1");
        var second = new ResultMember(UUID.randomUUID(), "次#2");
        var third = new ResultMember(UUID.randomUUID(), "途中帰還#3");
        var outsider = UUID.randomUUID();
        var result = new VictorySummary(17,
                Map.of(first.id(), 10.0, second.id(), 10.0, outsider, 200.0),
                Map.of(third.id(), 1), Map.of(), Map.of(second.id(), 30.0, third.id(), 10.0),
                List.of(first, second, third));
        var ranking = ChallengeVictoryRanking.from(result);
        assertEquals(List.of(first, second, third), ranking.rows().stream()
                .map(ChallengeVictoryRanking.Row::participant).toList());
        assertEquals(20.0, ranking.dealtTotal(), 0);
        assertEquals(40.0, ranking.takenTotal(), 0);
        assertEquals(0.0, ranking.healingTotal(), 0);
        assertEquals(new ChallengeVictoryRanking.Metric(1, 10.0, 50.0), ranking.rows().get(0).dealt());
        assertEquals(new ChallengeVictoryRanking.Metric(2, 10.0, 50.0), ranking.rows().get(1).dealt());
        assertEquals(new ChallengeVictoryRanking.Metric(1, 30.0, 75.0), ranking.rows().get(1).taken());
        assertEquals(new ChallengeVictoryRanking.Metric(2, 10.0, 25.0), ranking.rows().get(2).taken());
        assertEquals(new ChallengeVictoryRanking.Metric(3, 0.0, 0.0), ranking.rows().get(2).healing());
        assertEquals(1, ranking.rows().get(2).deaths());
    }
}
