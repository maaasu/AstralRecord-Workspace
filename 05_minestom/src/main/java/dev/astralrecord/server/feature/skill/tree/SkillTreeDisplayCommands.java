package dev.astralrecord.server.feature.skill.tree;

import dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeHighlight;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.item.ItemTooltip;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;

public final class SkillTreeDisplayCommands {
    private static final Map<String, String> STATUS_LABELS = ItemTooltip.statusLabels();

    private SkillTreeDisplayCommands() {}

    public static void add(Command command, PlayerSessions sessions, AstralApi api, MessageCatalog messages) {
        add(command, sessions, api, messages, null);
    }

    public static void add(Command command, PlayerSessions sessions, AstralApi api, MessageCatalog messages,
                           Function<Player, SkillTreeDisplays.OverviewResult> toggleOverview) {
        command.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            var language = sessions.language(player);
            if (!GameCommands.hasTokenCount(ctx, 2)) {
                messages.sendSystem(player, language, "skilltree_route_usage");
                return;
            }
            messages.sendSystem(player, language, "skilltree_help");
            api.skillTreeInitialPoints().ifPresentOrElse(
                    points -> messages.sendSystem(player, language, "skilltree_help_points",
                            Component.text(points.passive()), Component.text(points.classPoints())),
                    () -> messages.sendSystem(player, language, "skilltree_help_unavailable"));
        }, Literal("help"));

        CommandExecutor overview = (sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            var language = sessions.language(player);
            if (!GameCommands.hasTokenCount(ctx, 2)) {
                messages.sendSystem(player, language, "skilltree_route_usage");
                return;
            }
            if (toggleOverview == null) {
                messages.sendSystem(player, language, "skilltree_test_disabled");
                return;
            }
            String key = switch (toggleOverview.apply(player)) {
                case ENTERED -> "skilltree_overview_on";
                case EXITED -> "skilltree_overview_off";
                case OUTSIDE -> "skilltree_overview_outside";
                case WAITING -> "skilltree_overview_waiting";
                case UNSUPPORTED -> "skilltree_overview_bedrock_unsupported";
            };
            messages.sendSystem(player, language, key);
        };
        command.addSyntax(overview, Literal("overview"));
        command.addSyntax(overview, Literal("view"));

        var toggle = Word("enabled");
        toggle.setSuggestionCallback((sender, ctx, suggestion) -> {
            String prefix = GameCommands.suggestionPrefix(suggestion);
            for (String choice : List.of("true", "false")) {
                if (choice.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(choice));
            }
        });
        CommandExecutor highlight = (sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            var language = sessions.language(player);
            var current = SkillTreeHighlight.get(player);
            boolean enabled;
            if (GameCommands.hasTokenCount(ctx, 3)) enabled = !current.skills();
            else if (GameCommands.hasTokenCount(ctx, 4) && ctx.has(toggle)) {
                String value = ctx.get(toggle);
                if ("true".equalsIgnoreCase(value)) enabled = true;
                else if ("false".equalsIgnoreCase(value)) enabled = false;
                else {
                    messages.sendSystem(player, language, "skilltree_route_usage");
                    return;
                }
            } else {
                messages.sendSystem(player, language, "skilltree_route_usage");
                return;
            }
            new SkillTreeHighlight(enabled, current.statuses()).apply(player);
            messages.sendSystem(player, language, "skilltree_highlight", Component.text(enabled ? "ON" : "OFF"));
        };
        command.addSyntax(highlight, Literal("node"), Literal("highlight"));
        command.addSyntax(highlight, Literal("node"), Literal("highlight"), toggle);

        // ':' 区切りの複数指定と日本語ステータス名が Brigadier の word() で赤字になるため StringArray で受ける。
        var statuses = StringArray("statuses");
        statuses.setSuggestionCallback((sender, ctx, suggestions) -> {
            String raw = suggestions.getInput();
            String partial = raw.substring(raw.lastIndexOf(' ') + 1).replace("\0", "");
            suggestions.setStart(raw.lastIndexOf(' ') + 2);
            suggestions.setLength(partial.length());
            int start = partial.lastIndexOf(':') + 1;
            String previous = partial.substring(0, start);
            String prefix = partial.substring(start).toUpperCase(Locale.ROOT);
            if (start == 0) for (String clear : List.of("off", "clear")) {
                if (clear.startsWith(prefix.toLowerCase(Locale.ROOT))) suggestions.addEntry(new SuggestionEntry(clear));
            }
            var selected = java.util.Arrays.stream(previous.split(":")).map(SkillTreeDisplayCommands::resolveStatus)
                    .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
            STATUS_LABELS.entrySet().stream().filter(entry -> !selected.contains(entry.getKey()))
                    .flatMap(entry -> java.util.stream.Stream.of(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue()))
                    .filter(name -> name.toUpperCase(Locale.ROOT).startsWith(prefix)).sorted().distinct()
                    .forEach(name -> suggestions.addEntry(new SuggestionEntry(previous + name)));
        });
        CommandExecutor filter = (sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            var language = sessions.language(player);
            if (!(GameCommands.hasTokenCount(ctx, 3) || GameCommands.hasTokenCount(ctx, 4) && ctx.has(statuses))) {
                messages.sendSystem(player, language, "skilltree_route_usage");
                return;
            }
            var requested = ctx.has(statuses) ? String.join(" ", ctx.get(statuses)) : "off";
            var selected = new LinkedHashSet<String>();
            if (!requested.equalsIgnoreCase("off") && !requested.equalsIgnoreCase("clear")) {
                for (String token : requested.split(":", -1)) {
                    String id = resolveStatus(token);
                    if (id == null) {
                        messages.sendSystem(player, language, "skilltree_filter_invalid", Component.text(token));
                        return;
                    }
                    selected.add(id);
                }
            }
            new SkillTreeHighlight(SkillTreeHighlight.get(player).skills(), selected).apply(player);
            String display = selected.isEmpty() ? "OFF"
                    : selected.stream().map(STATUS_LABELS::get).collect(Collectors.joining(", "));
            messages.sendSystem(player, language, "skilltree_filter", Component.text(display));
        };
        command.addSyntax(filter, Literal("node"), Literal("filter"));
        command.addSyntax(filter, Literal("node"), Literal("filter"), statuses);
    }

    public static String resolveStatus(String token) {
        String id = token.toUpperCase(Locale.ROOT).replace('-', '_');
        if (STATUS_LABELS.containsKey(id)) return id;
        return STATUS_LABELS.entrySet().stream().filter(entry -> entry.getValue().equals(token))
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }
}
