package dev.astralrecord.server.feature.life.gathering;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import dev.astralrecord.server.shared.item.HotbarItems;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.arguments.ArgumentStringArray;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

final class GatheringCommands {
    private static final System.Logger LOG = System.getLogger(GatheringCommands.class.getName());
    private final Gatherings gatherings;
    private final BiConsumer<Player, Runnable> authorize;

    GatheringCommands(Gatherings gatherings, BiConsumer<Player, Runnable> authorize) {
        this.gatherings = gatherings;
        this.authorize = authorize;
    }

    Command command() {
        Command command = new Command("gathering");
        // namespace:id などの ':' が Brigadier の word() で赤字になるため StringArray で受ける。
        var gatheringId = choice("gatheringId", gatherings::objectIds, false, 3, null);
        var spawnerArgs = choice("spawnerId", gatherings::spawnerIds, true, 4, () -> List.of("1", "16", "64"));
        command.setCondition((sender, input) ->
                sender instanceof Player player && (input != null || gatherings.canAdmin(player)));
        command.setDefaultExecutor((sender, context) -> execute(sender, player -> gatherings.tell(player, "gathering_usage")));
        syntax(command, (player, context) -> reload(player, false), Literal("load"));
        syntax(command, (player, context) -> gatherings.tell(player, "P_5721",
                Component.text(String.join(", ", gatherings.objectIds())), Component.text(gatherings.nodeCount())), Literal("list"));
        syntax(command, (player, context) -> {
            String[] tokens = context.get(gatheringId);
            if (tokens.length == 1) spawn(player, tokens[0]);
            else gatherings.tell(player, "gathering_usage");
        }, Literal("spawn"), gatheringId);
        syntax(command, (player, context) -> reload(player, true), Literal("spawner"), Literal("reload"));
        syntax(command, (player, context) -> gatherings.tell(player, "P_5725",
                Component.text(String.join(", ", gatherings.spawnerIds())), Component.text(gatherings.placementCount())),
                Literal("spawner"), Literal("list"));
        command.addSyntax((sender, context) -> execute(sender, player -> {
            String[] tokens = context.get(spawnerArgs);
            if (tokens.length == 1 && context.getInput().strip().split("\\s+").length == 4) {
                give(player, tokens[0], 1);
            } else if (tokens.length == 2 && context.getInput().strip().split("\\s+").length == 5) {
                give(player, tokens[0], amount(tokens[1]));
            } else {
                gatherings.tell(player, "gathering_usage");
            }
        }), Literal("spawner"), Literal("item"), spawnerArgs);
        return command;
    }

    @FunctionalInterface
    private interface PlayerSyntax {
        void run(Player player, CommandContext context);
    }

    private void syntax(Command command, PlayerSyntax action, Argument<?>... arguments) {
        command.addSyntax((sender, context) -> execute(sender, player -> {
            if (context.getInput().strip().split("\\s+").length == arguments.length + 1) action.run(player, context);
            else gatherings.tell(player, "gathering_usage");
        }), arguments);
    }

    private void execute(CommandSender sender, Consumer<Player> action) {
        if (sender instanceof Player player) authorize.accept(player, () -> action.accept(player));
    }

    private ArgumentStringArray choice(String name, Supplier<List<String>> values, boolean tools,
                                       int tokenIndex, Supplier<List<String>> secondaryValues) {
        ArgumentStringArray argument = StringArray(name);
        argument.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !gatherings.canAdmin(player)
                    || (tools && !gatherings.canManageTools(player))) return;
            String input = suggestion.getInput();
            String cleaned = input.replace("\0", "").stripLeading();
            String[] tokens = cleaned.split("\\s+", -1);
            Supplier<List<String>> active;
            if (tokens.length == tokenIndex) {
                active = values;
            } else if (secondaryValues != null && tokens.length == tokenIndex + 1
                    && gatherings.spawnerIds().contains(tokens[tokenIndex - 1])) {
                active = secondaryValues;
            } else {
                return;
            }
            int start = input.lastIndexOf(' ') + 1;
            String partial = input.substring(start).replace("\0", "");
            suggestion.setStart(start + 1);
            suggestion.setLength(partial.length());
            String prefix = partial.toLowerCase(Locale.ROOT);
            active.get().stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .map(SuggestionEntry::new).forEach(suggestion::addEntry);
        });
        return argument;
    }

    private void reload(Player player, boolean spawnersOnly) {
        gatherings.refresh(player, () -> reloadDefinitions(player, spawnersOnly));
    }

    private void reloadDefinitions(Player player, boolean spawnersOnly) {
        try {
            Gatherings.Counts counts = gatherings.reload(spawnersOnly);
            if (spawnersOnly) gatherings.tell(player, "P_5724", Component.text(counts.spawners()));
            else gatherings.tell(player, "P_5720", Component.text(counts.objects()), Component.text(counts.spawners()));
        } catch (IOException failure) {
            gatherings.tell(player, "gathering_reload_failed");
            LOG.log(System.Logger.Level.WARNING, "採集の再読込に失敗しました", failure);
        }
    }

    private void spawn(Player player, String reference) {
        String id = GatheringDefinitions.referenceId(reference);
        if (!gatherings.objectIds().contains(id)) {
            gatherings.tell(player, "P_5722", Component.text(id));
            return;
        }
        var entity = gatherings.spawn(player, id);
        if (entity == null) gatherings.tell(player, "gathering_spawn_failed", Component.text(id));
        else gatherings.tell(player, "P_5723", Component.text(id), gatherings.copyable(player, entity.toString()));
    }

    private void give(Player player, String id, int amount) {
        if (!gatherings.inAdminMode(player)) {
            gatherings.tell(player, "P_5719");
            return;
        }
        var item = gatherings.spawnerItem(id);
        if (item == null) {
            gatherings.tell(player, "P_5708", Component.text(id));
            return;
        }
        if (!HotbarItems.add(player.getInventory(), item, amount)) {
            gatherings.tell(player, "gathering_hotbar_full");
            return;
        }
        gatherings.tell(player, "P_5714", gatherings.spawnerName(id), Component.text(amount));
    }

    private static int amount(String input) {
        try {
            return Math.max(1, Integer.parseInt(input));
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }
}
