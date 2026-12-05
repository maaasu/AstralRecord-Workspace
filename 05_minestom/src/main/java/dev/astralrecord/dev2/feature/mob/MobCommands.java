package dev.astralrecord.dev2.feature.mob;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.arguments.ArgumentString;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.PlayerInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.tag.Tag;

/** Paper の Mob・スポナー管理コマンド。 */
public final class MobCommands {
    private static final Tag<String> SPAWNER_ID = Tag.String("astralrecord_mob_spawner");
    private static final Tag<Boolean> BAG_DISPLAY = Tag.Boolean("astralrecord.bag_display");
    private static final Pattern TOKEN = Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)*'|\\S+");
    private static final int HOTBAR_SIZE = 9;
    private static final int MAX_TOOL_AMOUNT = HOTBAR_SIZE * 64;
    private static final System.Logger LOG = System.getLogger(MobCommands.class.getName());

    private final CombatMobs mobs;
    private final Predicate<Player> admin;
    private final MessageCatalog messages;
    private final Function<Player, String> language;

    private MobCommands(CombatMobs mobs, Predicate<Player> admin, MessageCatalog messages,
                        Function<Player, String> language) {
        this.mobs = mobs;
        this.admin = admin;
        this.messages = messages;
        this.language = language;
    }

    public static Command mob(CombatMobs mobs, CombatMobs.PlacementSource placements, Predicate<Player> admin,
                              Predicate<Player> adminMode, Command npc, ToIntFunction<String> npcDelete,
                              Supplier<List<String>> npcSelectors, MessageCatalog messages,
                              Function<Player, String> language) {
        var handler = new MobCommands(mobs, admin, messages, language);
        mobs.protectSpawnerPlacements(player -> handler.send(player, "mob_spawner_read_only"));
        Command mob = new Command("mob");
        mob.setCondition((sender, ignored) -> sender instanceof Player player && admin.test(player));
        mob.setDefaultExecutor((sender, ignored) -> handler.send((Player) sender, "mob_usage"));
        mob.addSyntax(handler.checked(2, "mob_usage", (sender, ignored) -> handler.reload((Player) sender, placements)),
                Literal("load"));
        mob.addSyntax(handler.checked(2, "mob_usage", (sender, ignored) -> handler.list((Player) sender)), Literal("list"));
        var spawn = namedSelector("mob", admin, () -> mobs.mobSelectors(true));
        mob.addSyntax(handler.checked(3, "mob_usage", (sender, args) -> handler.spawn((Player) sender, args.get(spawn))),
                Literal("spawn"), spawn);
        var delete = namedSelector("target", admin,
                () -> Stream.of(mobs.mobSelectors(false), mobs.instanceIds(), npcSelectors.get())
                .flatMap(Collection::stream).toList());
        mob.addSyntax(handler.checked(3, "mob_usage", (sender, args) -> {
            var player = (Player) sender;
            String target = args.get(delete);
            int count = mobs.delete(target);
            if (count == 0) count = npcDelete.applyAsInt(target);
            handler.send(player, count == 0 ? "P_5705" : "P_5706",
                    count == 0 ? Component.text(target) : Component.text(count));
        }), Literal("delete"), delete);
        mob.addSubcommands(handler.spawner(adminMode), npc);
        return mob;
    }

    public static Command display(SpawnerDisplays displays, Predicate<Player> spawnerViewer, MessageCatalog messages,
                                  Function<Player, String> language) {
        var command = new Command("mobspawnerdisplay");
        command.setCondition((sender, ignored) -> sender instanceof Player player && spawnerViewer.test(player));
        command.setDefaultExecutor((sender, ignored) -> messages.sendSystem((Player) sender,
                language.apply((Player) sender), "P_5738"));
        var mode = selector("mode", spawnerViewer, () -> Arrays.stream(SpawnerDisplays.Mode.values())
                .map(value -> value.name().toLowerCase(Locale.ROOT)).toList());
        command.addSyntax((sender, args) -> {
            var player = (Player) sender;
            if (!hasTokens(args, 2)) {
                messages.sendSystem(player, language.apply(player), "P_5738");
                return;
            }
            SpawnerDisplays.Mode selected;
            try {
                selected = SpawnerDisplays.Mode.valueOf(args.get(mode).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException invalid) {
                messages.sendSystem(player, language.apply(player), "P_5738");
                return;
            }
            displays.changeMode(player, selected).whenComplete((ignored, failure) -> player.scheduler().scheduleNextTick(() -> {
                if (!player.isOnline() || !spawnerViewer.test(player)) return;
                var key = failure == null ? switch (selected) {
                    case NORMAL -> "P_5735";
                    case LIGHT -> "P_5736";
                    case OFF -> "P_5737";
                } : "mob_display_save_failed";
                messages.sendSystem(player, language.apply(player), key);
            }));
        }, mode);
        return command;
    }

    public static boolean isSpawnerTool(ItemStack item) {
        return item.getTag(SPAWNER_ID) != null;
    }

    private Command spawner(Predicate<Player> adminMode) {
        var command = new Command("spawner");
        command.setCondition((sender, ignored) -> sender instanceof Player player && admin.test(player));
        command.setDefaultExecutor((sender, ignored) -> send((Player) sender, "mob_spawner_usage"));
        command.addSyntax(checked(3, "mob_spawner_usage", (sender, ignored) -> send((Player) sender, "mob_spawner_read_only")),
                Literal("reload"));
        command.addSyntax(checked(3, "mob_spawner_usage", (sender, ignored) -> send((Player) sender, "P_5713",
                Component.text(String.join(", ", mobs.spawnerIds())), Component.text(mobs.placementCount()))), Literal("list"));
        var id = selector("spawner", adminMode, mobs::spawnerIds);
        var amount = Word("amount");
        suggest(amount, adminMode, context -> {
            var selected = context.get(id);
            return selected != null && mobs.tool(selected) != null ? List.of("1", "16", "64") : List.of();
        }, false);
        command.addSyntax(checked(4, "mob_spawner_usage", (sender, args) -> give((Player) sender, adminMode, args.get(id), 1)),
                Literal("item"), id);
        command.addSyntax(checked(5, "mob_spawner_usage", (sender, args) -> {
            int count;
            try {
                count = Math.max(1, Integer.parseInt(args.get(amount)));
            } catch (NumberFormatException invalid) {
                count = 1;
            }
            give((Player) sender, adminMode, args.get(id), count);
        }), Literal("item"), id, amount);
        return command;
    }

    private void reload(Player player, CombatMobs.PlacementSource placements) {
        mobs.refreshPlacements(placements).whenComplete((count, failure) -> player.scheduler().scheduleNextTick(() -> {
            if (!player.isOnline() || !admin.test(player)) return;
            if (failure == null) send(player, "P_5700", Component.text(count));
            else failed(player, "Mob の定義・配置を再読み込みできませんでした。");
        }));
    }

    private void list(Player player) {
        var ids = mobs.mobIds();
        if (ids.isEmpty()) send(player, "P_5701");
        else send(player, "P_5702", Component.text(String.join(", ", ids)));
    }

    private void spawn(Player player, String selector) {
        var instance = player.getInstance();
        var position = player.getPosition();
        if (instance == null) return;
        mobs.resolveSpawn(selector).whenComplete((definition, failure) -> player.scheduler().scheduleNextTick(() -> {
            if (!player.isOnline() || !admin.test(player) || player.getInstance() != instance) return;
            if (failure != null) {
                failed(player, "Mob の詳細を取得できませんでした。");
            } else if (definition == null) {
                send(player, "P_5703", Component.text(selector));
            } else {
                mobs.spawn(definition, instance, position).whenComplete((mob, spawnFailure) ->
                        player.scheduler().scheduleNextTick(() -> {
                            if (!player.isOnline() || !admin.test(player)) return;
                            if (spawnFailure == null) send(player, "P_5704", Component.text(mob.mobId()),
                                    Component.text(mob.getUuid().toString()));
                            else failed(player, "Mob を出現させられませんでした。");
                        }));
            }
        }));
    }

    private void give(Player player, Predicate<Player> adminMode, String id, int count) {
        if (!adminMode.test(player)) {
            send(player, "P_5719");
            return;
        }
        var tool = mobs.tool(id);
        if (tool == null) {
            send(player, "P_5708", Component.text(id));
            return;
        }
        if (count > MAX_TOOL_AMOUNT) {
            send(player, "mob_tool_hotbar_full");
            return;
        }
        String viewerLanguage = language.apply(player);
        Component label = tool.label().isBlank() ? messages.component(viewerLanguage, "mob_no_candidates")
                : Component.text(tool.label());
        var lore = new ArrayList<Component>();
        lore.add(messages.component(viewerLanguage, "mob_tool_notice"));
        if (!tool.region().isBlank()) lore.add(messages.component(viewerLanguage, "mob_tool_region", Component.text(tool.region())));
        lore.add(messages.component(viewerLanguage, "mob_tool_radius", Component.text(tool.radius()), Component.text(tool.interval())));
        lore.add(messages.component(viewerLanguage, "mob_tool_limits", Component.text(tool.siteLimit()),
                Component.text(tool.nearbyLimit()), Component.text(tool.playerLimit())));
        for (var target : tool.targets()) lore.add(Component.text(target));
        var item = ItemStack.builder(tool.material()).amount(count)
                .customName(messages.component(viewerLanguage, "P_5730", label)).lore(lore)
                .set(SPAWNER_ID, id).build();
        if (addToHotbar(player.getInventory(), item)) {
            send(player, "P_5714", label, Component.text(count));
        } else {
            send(player, "mob_tool_hotbar_full");
        }
    }

    static boolean addToHotbar(PlayerInventory inventory, ItemStack item) {
        synchronized (inventory) {
            // Dev2 では通常インベントリからのドラッグが抑止されるので、手持ちに切り替えられる枠だけを使う。
            var update = new LinkedHashMap<Integer, ItemStack>();
            int remaining = item.amount();
            for (int slot = 0; slot < HOTBAR_SIZE && remaining > 0; slot++) {
                var previous = inventory.getItemStack(slot);
                boolean empty = previous.isAir() || Boolean.TRUE.equals(previous.getTag(BAG_DISPLAY));
                if (!empty && !previous.isSimilar(item)) continue;
                int existing = empty ? 0 : previous.amount();
                int added = Math.min(remaining, item.maxStackSize() - existing);
                if (added <= 0) continue;
                update.put(slot, item.withAmount(existing + added));
                remaining -= added;
            }
            if (remaining > 0) return false;
            update.forEach(inventory::setItemStack);
            return true;
        }
    }

    private void failed(Player player, String log) {
        LOG.log(System.Logger.Level.WARNING, log);
        send(player, "mob_operation_failed");
    }

    private void send(Player player, String key, Component... arguments) {
        messages.sendSystem(player, language.apply(player), key, arguments);
    }

    private CommandExecutor checked(int count, String usage, CommandExecutor action) {
        return (sender, context) -> {
            if (hasTokens(context, count)) action.apply(sender, context);
            else send((Player) sender, usage);
        };
    }

    private static boolean hasTokens(CommandContext context, int count) {
        // 固定長の構文解析が余分な引数を読み飛ばしても実行せず、引用した Mob 名は1引数とする。
        return TOKEN.matcher(context.getInput()).results().limit((long) count + 1).count() == count;
    }

    private static ArgumentWord selector(String id, Predicate<Player> permitted, Supplier<? extends Collection<String>> choices) {
        var argument = Word(id);
        suggest(argument, permitted, ignored -> choices.get(), false);
        return argument;
    }

    private static ArgumentString namedSelector(String id, Predicate<Player> permitted,
                                                Supplier<? extends Collection<String>> choices) {
        var argument = new ArgumentString(id);
        suggest(argument, permitted, ignored -> choices.get(), true);
        return argument;
    }

    private static void suggest(Argument<String> argument, Predicate<Player> permitted,
                                Function<CommandContext, ? extends Collection<String>> choices, boolean quoted) {
        argument.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !permitted.test(player)) return;
            String input = suggestion.getInput();
            int start = quoted ? suggestion.getStart() : input.lastIndexOf(' ') + 1;
            String prefix = input.substring(start).replace("\0", "").replaceFirst("^[\"']", "").toLowerCase(Locale.ROOT);
            if (input.endsWith("\0")) suggestion.setLength(0);
            choices.apply(context).stream().filter(candidate -> candidate.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .distinct().sorted(String.CASE_INSENSITIVE_ORDER)
                    .map(candidate -> quoted && !candidate.matches("[a-zA-Z0-9_+.-]+")
                            ? "\"" + candidate.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" : candidate)
                    .forEach(candidate -> suggestion.addEntry(new SuggestionEntry(candidate)));
        });
    }
}
