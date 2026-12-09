package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeRuns.VictorySummary;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.function.IntFunction;
import java.util.Locale;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** パックの有無を問わず読める、勝利時に確定した戦績。 */
public final class ChallengeVictoryNotice {
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();

    public record PlaqueBook(List<Component> measurementPages, IntFunction<Component> text) {}

    private ChallengeVictoryNotice() {}

    public static Component render(MessageCatalog messages, String language, boolean boss, String name,
                            VictorySummary result, UUID player) {
        var title = messages.system(language, boss ? "P_6511" : "challenge_dungeon_victory",
                COLORS.deserialize(name.replace('§', '&')), Component.text(result.elapsedSeconds()));
        if (!result.roster().isEmpty()) return title.append(Component.newline()).append(ranking(messages, language, result));
        return title.append(Component.newline()).append(damageLine(messages, language, result, player))
                .append(Component.newline()).append(takenLine(messages, language, result, player))
                .append(Component.newline()).append(healingLine(messages, language, result, player))
                .append(Component.newline()).append(deathLine(messages, language, result, player));
    }

    public static Component plaque(MessageCatalog messages, String language, boolean boss, String name,
                             VictorySummary result, UUID player, int seconds) {
        var title = messages.component(language, boss ? "P_6511" : "challenge_dungeon_victory",
                COLORS.deserialize(name.replace('§', '&')), Component.text(result.elapsedSeconds()));
        return footer(messages, language, personal(messages, language, title, result, player), seconds);
    }

    private static Component personal(MessageCatalog messages, String language, Component title, VictorySummary result, UUID player) {
        return title.append(Component.newline()).append(damageLine(messages, language, result, player))
                .append(Component.newline()).append(takenLine(messages, language, result, player))
                .append(Component.newline()).append(healingLine(messages, language, result, player))
                .append(Component.newline()).append(deathLine(messages, language, result, player));
    }

    /** 各ページを開始時に固定し、表示更新では帰還秒数だけを差し替える。 */
    public static PlaqueBook plaqueBook(MessageCatalog messages, String language, boolean boss, String name,
                                 VictorySummary result, UUID player, int initial, List<Component> rewardLines) {
        return plaqueBook(messages, language, boss, name, result, player, initial, rewardLines, List.of());
    }

    public static PlaqueBook plaqueBook(MessageCatalog messages, String language, boolean boss, String name,
                                 VictorySummary result, UUID player, int initial, List<Component> rewardLines,
                                 List<Component> settledDefeatLines) {
        var title = messages.component(language, boss ? "P_6511" : "challenge_dungeon_victory",
                COLORS.deserialize(name.replace('§', '&')), Component.text(result.elapsedSeconds()));
        List<Component> pages = new ArrayList<>();
        pages.add(personal(messages, language, title, result, player));

        addRewardPages(messages, language, title, "challenge_result_settled_defeat_header", settledDefeatLines, pages);
        addRewardPages(messages, language, title, "challenge_result_rewards_header", rewardLines, pages);

        var standings = ChallengeVictoryRanking.from(result);
        var rows = standings.rows();
        for (int page = 0; page < rows.size(); page++) {
            pages.add(title.append(Component.newline()).append(messages.component(language, "challenge_result_standings_page",
                    Component.text(page + 1), Component.text(rows.size())))
                    .append(Component.newline()).append(member(messages, language, rows.get(page))));
        }
        var fixed = List.copyOf(pages);
        int duration = Math.clamp(initial / fixed.size(), 1, 4);
        var measurementPages = fixed.stream().map(page -> footer(messages, language, page, initial)).toList();
        return new PlaqueBook(measurementPages, seconds -> footer(messages, language,
                fixed.get((Math.max(0, initial - seconds) / duration) % fixed.size()), seconds));
    }

    private static void addRewardPages(MessageCatalog messages, String language, Component title, String label,
                                       List<Component> lines, List<Component> pages) {
        int count = Math.ceilDiv(lines.size(), 3);
        for (int page = 0; page < count; page++) {
            var body = Component.text().append(title)
                    .append(Component.newline()).append(messages.component(language, label,
                            Component.text(page + 1), Component.text(count)));
            for (int slot = 0; slot < 3; slot++) {
                int index = page * 3 + slot;
                body.append(Component.newline()).append(index < lines.size() ? lines.get(index) : Component.space());
            }
            pages.add(body.build());
        }
    }

    private static Component footer(MessageCatalog messages, String language, Component body, int seconds) {
        return body.append(Component.newline()).append(messages.component(language, "P_6557", Component.text(seconds)));
    }

    private static Component ranking(MessageCatalog messages, String language, VictorySummary result) {
        var standings = ChallengeVictoryRanking.from(result);
        var text = Component.text().append(messages.component(language, "challenge_result_ranking_title"))
                .append(Component.newline()).append(messages.component(language, "challenge_result_ranking_total",
                        whole(standings.dealtTotal()), whole(standings.takenTotal()), whole(standings.healingTotal())));
        for (var row : standings.rows()) {
            text.append(Component.newline()).append(Component.newline()).append(member(messages, language, row));
        }
        return text.build();
    }

    private static Component member(MessageCatalog messages, String language, ChallengeVictoryRanking.Row row) {
        return messages.component(language, "challenge_result_ranking_member", Component.text(row.dealt().rank()),
                        Component.text(row.participant().name()), Component.text(row.deaths()))
                .append(Component.newline())
                .append(messages.component(language, "challenge_result_ranking_dealt", whole(row.dealt().amount()),
                        percentage(row.dealt().percent())))
                .append(Component.newline())
                .append(messages.component(language, "challenge_result_ranking_taken_healed",
                        whole(row.taken().amount()), Component.text(row.taken().rank()), percentage(row.taken().percent()),
                        whole(row.healing().amount()), Component.text(row.healing().rank()), percentage(row.healing().percent())));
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
