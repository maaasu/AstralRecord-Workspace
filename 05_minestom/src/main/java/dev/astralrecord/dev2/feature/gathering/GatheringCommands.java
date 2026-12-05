package dev.astralrecord.dev2.feature.gathering;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.tag.Tag;

final class GatheringCommands {
    private static final System.Logger LOG = System.getLogger(GatheringCommands.class.getName());
    private static final Tag<Boolean> BAG_DISPLAY = Tag.Boolean("astralrecord.bag_display");
    private static final int HOTBAR_SIZE = 9;
    private final Gatherings gatherings;

    GatheringCommands(Gatherings gatherings) {
        this.gatherings = gatherings;
    }

    Command command() {
        Command command = new Command("gathering");
        var gatheringId = choice("gatheringId", gatherings::objectIds, false);
        var spawnerId = choice("spawnerId", gatherings::spawnerIds, true);
        var amount = choice("amount", () -> List.of("1", "16", "64"), true);
        command.setCondition((sender, input) -> input != null || sender instanceof Player player && gatherings.canAdmin(player));
        command.setDefaultExecutor((sender, context) -> execute(sender, player -> gatherings.tell(player, "gathering_usage")));
        syntax(command, (player, context) -> reload(player, false), Literal("load"));
        syntax(command, (player, context) -> gatherings.tell(player, "P_5721",
                Component.text(String.join(", ", gatherings.objectIds())), Component.text(gatherings.nodeCount())), Literal("list"));
        syntax(command, (player, context) -> spawn(player, context.get(gatheringId)), Literal("spawn"), gatheringId);
        syntax(command, (player, context) -> reload(player, true), Literal("spawner"), Literal("reload"));
        syntax(command, (player, context) -> gatherings.tell(player, "P_5725",
                Component.text(String.join(", ", gatherings.spawnerIds())), Component.text(gatherings.placementCount())),
                Literal("spawner"), Literal("list"));
        syntax(command, (player, context) -> give(player, context.get(spawnerId), 1),
                Literal("spawner"), Literal("item"), spawnerId);
        syntax(command, (player, context) -> give(player, context.get(spawnerId), amount(context.get(amount))),
                Literal("spawner"), Literal("item"), spawnerId, amount);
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
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("プレイヤーのみ実行できます。"));
        } else if (!gatherings.canAdmin(player)) {
            gatherings.tell(player, "gathering_denied");
        } else {
            action.accept(player);
        }
    }

    private ArgumentWord choice(String name, Supplier<List<String>> values, boolean tools) {
        ArgumentWord argument = Word(name);
        argument.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !gatherings.canAdmin(player)
                    || (tools && !gatherings.canManageTools(player))) return;
            String input = suggestion.getInput();
            String[] tokens = input.strip().split("\\s+");
            if ("amount".equals(name) && (tokens.length < 4 || !gatherings.spawnerIds().contains(tokens[3]))) return;
            int start = input.lastIndexOf(' ') + 1;
            String partial = input.substring(start).replace("\0", "");
            suggestion.setStart(start + 1);
            suggestion.setLength(partial.length());
            String prefix = partial.toLowerCase(Locale.ROOT);
            values.get().stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .map(SuggestionEntry::new).forEach(suggestion::addEntry);
        });
        return argument;
    }

    private void reload(Player player, boolean spawnersOnly) {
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
        else gatherings.tell(player, "P_5723", Component.text(id), Component.text(entity.toString()));
    }

    private void give(Player player, String id, int amount) {
        if (!gatherings.canManageTools(player)) {
            gatherings.tell(player, "P_5719");
            return;
        }
        var item = gatherings.spawnerItem(id);
        if (item == null) {
            gatherings.tell(player, "P_5708", Component.text(id));
            return;
        }
        if (!giveToHotbar(player, item, amount)) {
            gatherings.tell(player, "P_5241");
            return;
        }
        gatherings.tell(player, "P_5714", gatherings.spawnerName(id), Component.text(amount));
    }

    private static boolean giveToHotbar(Player player, ItemStack item, int amount) {
        var inventory = player.getInventory();
        synchronized (inventory) {
            var changes = new LinkedHashMap<Integer, ItemStack>();
            int remaining = amount;
            for (int slot = 0; slot < HOTBAR_SIZE && remaining > 0; slot++) {
                ItemStack current = inventory.getItemStack(slot);
                boolean empty = current.isAir() || Boolean.TRUE.equals(current.getTag(BAG_DISPLAY));
                if (!empty && !current.isSimilar(item)) continue;
                int existing = empty ? 0 : current.amount();
                int added = Math.min(remaining, item.maxStackSize() - existing);
                if (added <= 0) continue;
                changes.put(slot, item.withAmount(existing + added));
                remaining -= added;
            }
            if (remaining > 0) return false;
            changes.forEach(inventory::setItemStack);
            return true;
        }
    }

    private static int amount(String input) {
        try {
            return Math.max(1, Integer.parseInt(input));
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }
}
