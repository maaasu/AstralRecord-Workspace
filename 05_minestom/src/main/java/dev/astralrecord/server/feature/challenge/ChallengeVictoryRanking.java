package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeRuns.VictorySummary;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.ResultMember;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToDoubleFunction;

/** 確定した参加者順を同点の基準に使い、各指標の順位と構成比を計算する。 */
public final class ChallengeVictoryRanking {
    private ChallengeVictoryRanking() {}

    public record Metric(int rank, double amount, double percent) {}
    public record Row(ResultMember participant, Metric dealt, Metric taken, Metric healing, int deaths) {}
    public record Standings(double dealtTotal, double takenTotal, double healingTotal, List<Row> rows) {}
    private record Totals(double total, List<ResultMember> order, Map<UUID, Metric> values) {}

    public static Standings from(VictorySummary result) {
        var roster = result.roster();
        var dealt = order(roster, member -> result.damageFor(member.id()));
        var taken = order(roster, member -> result.takenFor(member.id()));
        var healed = order(roster, member -> result.healingFor(member.id()));
        List<Row> rows = new ArrayList<>(roster.size());
        for (var member : dealt.order()) {
            var id = member.id();
            rows.add(new Row(member, dealt.values().get(id), taken.values().get(id),
                    healed.values().get(id), result.deathsFor(id)));
        }
        return new Standings(dealt.total(), taken.total(), healed.total(), List.copyOf(rows));
    }

    private static Totals order(List<ResultMember> roster, ToDoubleFunction<ResultMember> read) {
        var sorted = roster.stream().sorted(Comparator.comparingDouble(read).reversed()).toList();
        double total = roster.stream().mapToDouble(read).sum();
        Map<UUID, Metric> values = new HashMap<>();
        for (int i = 0; i < sorted.size(); i++) {
            var member = sorted.get(i);
            double amount = read.applyAsDouble(member);
            values.put(member.id(), new Metric(i + 1, amount, total > 0.0 ? amount / total * 100.0 : 0.0));
        }
        return new Totals(total, sorted, values);
    }
}
