package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.VictorySummary;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** パックの有無を問わず読める、勝利時に確定した戦績。 */
final class ChallengeVictoryNotice {
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();

    private ChallengeVictoryNotice() {}

    static Component render(MessageCatalog messages, String language, boolean boss, String name,
                            VictorySummary result, UUID player) {
        var title = messages.system(language, boss ? "P_6511" : "challenge_dungeon_victory",
                COLORS.deserialize(name.replace('§', '&')), Component.text(result.elapsedSeconds()));
        if (!result.roster().isEmpty()) return title.append(Component.newline()).append(ranking(messages, language, result));
        return title.append(Component.newline()).append(damageLine(messages, language, result, player))
                .append(Component.newline()).append(takenLine(messages, language, result, player))
                .append(Component.newline()).append(healingLine(messages, language, result, player))
                .append(Component.newline()).append(deathLine(messages, language, result, player));
    }

    static Component plaque(MessageCatalog messages, String language, boolean boss, String name,
                             VictorySummary result, UUID player, int seconds) {
        var title = messages.component(language, boss ? "P_6511" : "challenge_dungeon_victory",
                COLORS.deserialize(name.replace('§', '&')), Component.text(result.elapsedSeconds()));
        return title.append(Component.newline()).append(damageLine(messages, language, result, player))
                .append(Component.newline()).append(takenLine(messages, language, result, player))
                .append(Component.newline()).append(healingLine(messages, language, result, player))
                .append(Component.newline()).append(deathLine(messages, language, result, player))
                .append(Component.newline()).append(messages.component(language, "P_6557", Component.text(seconds)));
    }

    /** 移動までの同じ時間内で、戦績と本人の報酬を最大3行ずつ切り替える。 */
    static Component plaque(MessageCatalog messages, String language, boolean boss, String name,
                            VictorySummary result, UUID player, int initial, int seconds, List<Component> rewardLines) {
        int pages = 1 + Math.ceilDiv(rewardLines.size(), 3);
        int secondsPerPage = Math.clamp(initial / pages, 1, 4);
        int page = (Math.max(0, initial - seconds) / secondsPerPage) % pages;
        if (page == 0) return plaque(messages, language, boss, name, result, player, seconds);
        var body = Component.text().append(messages.component(language, boss ? "P_6511" : "challenge_dungeon_victory",
                        COLORS.deserialize(name.replace('§', '&')), Component.text(result.elapsedSeconds())))
                .append(Component.newline()).append(messages.component(language, "challenge_result_rewards_header",
                        Component.text(page), Component.text(pages - 1)));
        for (int slot = 0; slot < 3; slot++) {
            int index = (page - 1) * 3 + slot;
            body.append(Component.newline()).append(index < rewardLines.size() ? rewardLines.get(index) : Component.space());
        }
        return body.append(Component.newline()).append(messages.component(language, "P_6557", Component.text(seconds))).build();
    }

    private static Component ranking(MessageCatalog messages, String language, VictorySummary result) {
        var standings = ChallengeVictoryRanking.from(result);
        var text = Component.text().append(messages.component(language, "challenge_result_ranking_title"))
                .append(Component.newline()).append(messages.component(language, "challenge_result_ranking_total",
                        whole(standings.dealtTotal()), whole(standings.takenTotal()), whole(standings.healingTotal())));
        for (var row : standings.rows()) {
            text.append(Component.newline()).append(Component.newline())
                    .append(messages.component(language, "challenge_result_ranking_member", Component.text(row.dealt().rank()),
                            Component.text(row.participant().name()), Component.text(row.deaths())))
                    .append(Component.newline())
                    .append(messages.component(language, "challenge_result_ranking_dealt", whole(row.dealt().amount()),
                            percentage(row.dealt().percent())))
                    .append(Component.newline())
                    .append(messages.component(language, "challenge_result_ranking_taken_healed",
                            whole(row.taken().amount()), Component.text(row.taken().rank()), percentage(row.taken().percent()),
                            whole(row.healing().amount()), Component.text(row.healing().rank()), percentage(row.healing().percent())));
        }
        return text.build();
    }

    private static Component whole(double value) { return Component.text(String.format(Locale.ROOT, "%,.0f", value)); }
    private static Component percentage(double value) { return Component.text(String.format(Locale.ROOT, "%.1f", value)); }

    private static Component takenLine(MessageCatalog messages, String language, VictorySummary result, UUID player) {
        var amount = NumberFormat.getNumberInstance(Locale.JAPAN);
        amount.setMaximumFractionDigits(1);
        return messages.component(language, "challenge_result_personal_taken",
                Component.text(amount.format(result.takenFor(player))));
    }

    private static Component healingLine(MessageCatalog messages, String language, VictorySummary result, UUID player) {
        var amount = NumberFormat.getNumberInstance(Locale.JAPAN);
        amount.setMaximumFractionDigits(1);
        return messages.component(language, "challenge_result_personal_healing",
                Component.text(amount.format(result.healingFor(player))));
    }

    private static Component deathLine(MessageCatalog messages, String language, VictorySummary result, UUID player) {
        return messages.component(language, "challenge_result_personal_deaths", Component.text(result.deathsFor(player)));
    }

    private static Component damageLine(MessageCatalog messages, String language, VictorySummary result, UUID player) {
        var amount = NumberFormat.getNumberInstance(Locale.JAPAN);
        amount.setMaximumFractionDigits(1);
        return messages.component(language, "challenge_result_personal_damage",
                Component.text(amount.format(result.damageFor(player))));
    }
}
