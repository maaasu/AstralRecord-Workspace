package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeRuns.VictorySummary;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** 確定した同じ戦績を、チャットの各行と討伐地点の参加者別プレートへ整形する。 */
public final class ChallengeVictoryNotice {
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final Component RULE = Component.text("◈───────────◈", NamedTextColor.DARK_GRAY);
    private static final int DETAIL_LINES = 6;

    public record PlaqueBook(List<Component> measurementPages, IntFunction<Component> text,
                             IntFunction<Component> fallback) {}

    private ChallengeVictoryNotice() {}

    public static List<Component> chatLines(MessageCatalog messages, String language, boolean boss, String name,
                                             VictorySummary result) {
        var lines = new ArrayList<Component>();
        lines.add(boss ? messages.component(language, "P_6511", name(name), Component.text(result.elapsedSeconds()))
                : elapsed(messages, language, result));
        for (var group : standings(messages, language, result)) lines.addAll(group);
        var prefix = messages.component(language, "P_5940").append(Component.space());
        return lines.stream().map(prefix::append).toList();
    }

    public static PlaqueBook plaqueBook(MessageCatalog messages, String language, boolean boss, String name,
                                         VictorySummary result, int initial, List<Component> rewardLines,
                                         List<Component> settledDefeatLines) {
        var title = messages.component(language, boss ? "P_6554" : "P_6555", name(name));
        var elapsed = elapsed(messages, language, result);
        var ranking = standings(messages, language, result);
        var groups = new ArrayList<List<Component>>();
        groups.add(List.of(elapsed));
        if (!settledDefeatLines.isEmpty()) {
            groups.add(List.of(messages.component(language, "P_8080")));
            settledDefeatLines.forEach(line -> groups.add(List.of(line)));
        }
        if (!rewardLines.isEmpty()) {
            groups.add(List.of(messages.component(language, boss ? "P_8080" : "P_8088")));
            rewardLines.forEach(line -> groups.add(List.of(line)));
        }
        groups.addAll(ranking);

        var pages = new ArrayList<Component>();
        var details = new ArrayList<Component>();
        for (var group : groups) {
            if (!details.isEmpty() && details.size() + group.size() > DETAIL_LINES) {
                pages.add(Component.join(JoinConfiguration.newlines(), details));
                details.clear();
            }
            details.addAll(group);
        }
        pages.add(Component.join(JoinConfiguration.newlines(), details));
        IntFunction<Component> countdown = seconds -> messages.component(language, "P_6557", Component.text(seconds));
        java.util.function.BiFunction<Component, Integer, Component> pageText = (page, seconds) -> title
                .append(Component.newline()).append(countdown.apply(seconds))
                .append(Component.newline()).append(Component.newline()).append(page);
        int duration = Math.clamp(initial / pages.size(), 1, 3);
        var fullRanking = Component.join(JoinConfiguration.separator(Component.newline().append(Component.newline())),
                ranking.stream().map(group -> Component.join(JoinConfiguration.newlines(), group)).toList());
        var fallbackDetails = Component.newline().append(Component.newline()).append(RULE).append(Component.newline())
                .append(fullRanking);
        if (!settledDefeatLines.isEmpty()) fallbackDetails = fallbackDetails.append(Component.newline())
                .append(Component.newline()).append(RULE).append(Component.newline())
                .append(messages.component(language, "P_8080")).append(Component.newline())
                .append(Component.join(JoinConfiguration.newlines(), settledDefeatLines));
        var fixed = fallbackDetails;
        return new PlaqueBook(pages.stream().map(page -> pageText.apply(page, initial)).toList(),
                seconds -> pageText.apply(pages.get((Math.max(0, initial - seconds) / duration) % pages.size()), seconds),
                seconds -> title.append(Component.newline()).append(elapsed).append(Component.text(" │ ", NamedTextColor.DARK_GRAY))
                        .append(countdown.apply(seconds)).append(fixed));
    }

    private static List<List<Component>> standings(MessageCatalog messages, String language, VictorySummary result) {
        var standings = ChallengeVictoryRanking.from(result);
        var groups = new ArrayList<List<Component>>();
        groups.add(List.of(messages.component(language, "P_6561"), messages.component(language, "P_6560",
                messages.component(language, "P_6550", whole(standings.dealtTotal())),
                messages.component(language, "P_6551", whole(standings.takenTotal())),
                messages.component(language, "P_6552", whole(standings.healingTotal())))));
        for (var row : standings.rows()) {
            var lines = new ArrayList<Component>();
            lines.add(messages.component(language, "P_6553", Component.text(row.dealt().rank()),
                    Component.text(row.participant().name()), Component.text(row.deaths())));
            lines.add(messages.component(language, "P_6558", whole(row.dealt().amount()), percent(row.dealt().percent())));
            var values = new Component[] {whole(row.taken().amount()), Component.text(row.taken().rank()),
                    percent(row.taken().percent()), whole(row.healing().amount()), Component.text(row.healing().rank()),
                    percent(row.healing().percent())};
            Arrays.stream(messages.text(language, "P_6559").split("\\R")).map(COLORS::deserialize)
                    .map(line -> MessageCatalog.insert(line, values)).forEach(lines::add);
            groups.add(lines);
        }
        return groups;
    }

    private static Component name(String name) { return COLORS.deserialize(name.replace('§', '&')); }
    private static Component elapsed(MessageCatalog messages, String language, VictorySummary result) {
        return messages.component(language, "P_6556", Component.text(result.elapsedSeconds()));
    }
    private static Component whole(double value) { return Component.text(String.format(Locale.ROOT, "%,.0f", value)); }
    private static Component percent(double value) { return Component.text(String.format(Locale.ROOT, "%.1f", value)); }
}
