package dev.astralrecord.server.feature.challenge;

import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.ServerSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.condition.CommandCondition;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import dev.astralrecord.server.core.GameCommands;

/** 挑戦コマンドの構文と表示を担当し、状態操作を各サービスに委譲する。 */
public final class ChallengeCommands {
    public enum Kind { BOSS, DUNGEON }

    public record Active(Kind kind, UUID id, String description) {}

    public record Entry(Kind kind, String id, String displayName, Integer recommendedLevel,
                 List<String> details, boolean available) {}

    public interface Actions {
        boolean maySuggestAdmin(Player player);
        CommandCondition adminPlayerCondition();
        void authorizeAdmin(Player player, Runnable action);
        String message(CommandSender sender, String key, Object... args);
        default Component notice(CommandSender sender, String key, Object... args) {
            return Component.text(message(sender, key, args));
        }
        Integer horologiumRecommendedLevel();
        void startHorologium(Player player);
        void cancelBoss(Player player);
        List<Active> activeChallenges();
        boolean stopBoss(String selector);
        boolean teleportToLeader(Player player, Kind kind, UUID id);
        void startDungeon(Player player, String id);
        void leaveDungeon(Player player);
        void skipDungeon(Player player);
        boolean joinEmergency(Player player, UUID sessionId, int roomId);
        List<Entry> entries();
        default ItemStack entryIcon(Entry entry, Component title, List<Component> lore) {
            return null;
        }
        void teleportToEntry(Player player, Kind kind, String id);
        boolean openDrop(Player player);
    }

    private static final List<String> BOSS_PUBLIC = List.of("horologium", "cancel");
    private static final List<String> BOSS_ADMIN = List.of("instances", "list", "stop", "teleport");
    private static final List<String> DUNGEON_PUBLIC = List.of("start", "leave");
    private static final List<String> DUNGEON_ADMIN = List.of("skip");
    private final Actions actions;
    private final ChallengeCommandMenus menus;

    private ChallengeCommands(Actions actions) {
        this.actions = actions;
        menus = new ChallengeCommandMenus(actions);
    }

    public static void register(Actions actions) {
        var commands = new ChallengeCommands(actions);
        commands.register("boss", commands::boss, BOSS_PUBLIC, BOSS_ADMIN, true);
        commands.register("dungeon", commands::dungeon, DUNGEON_PUBLIC, DUNGEON_ADMIN, false);
        commands.register("drop", commands::drop, List.of(), List.of(), false);
        commands.registerEntry("bosstp", Kind.BOSS);
        commands.registerEntry("dungeontp", Kind.DUNGEON);
        commands.registerEntry("instancetp", null);
    }

    private void registerEntry(String name, Kind initialKind) {
        var command = new Command(name);
        command.setCondition(actions.adminPlayerCondition());
        command.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            actions.authorizeAdmin(player, () -> {
                if (GameCommands.hasTokenCount(ctx, 1)) menus.open(player, initialKind);
                else send(sender, "challenge_tp_usage", "/" + name);
            });
        });
        MinecraftServer.getCommandManager().register(command);
    }

    private void register(String name, Invocation invocation,
                          List<String> publicActions, List<String> adminActions,
                          boolean allowConsoleAdmin) {
        var command = new Command(name);
        var action = Word("action");
        var arguments = StringArray("arguments");
        if (!publicActions.isEmpty() || !adminActions.isEmpty()) {
            action.setSuggestionCallback((sender, ctx, suggestion) -> {
                String input = suggestion.getInput();
                String prefix = input.substring(input.lastIndexOf(' ') + 1)
                        .replace("\0", "").toLowerCase(Locale.ROOT);
                if (input.endsWith("\0")) suggestion.setLength(0);
                if (sender instanceof Player) addSuggestions(suggestion, publicActions, prefix);
                if (allowConsoleAdmin ? maySuggestAdmin(sender)
                        : sender instanceof Player player && actions.maySuggestAdmin(player)) {
                    addSuggestions(suggestion, adminActions, prefix);
                }
            });
        }
        CommandExecutor execute = (sender, ctx) -> {
            String[] tokens = ctx.getInput().strip().split("\\s+");
            invocation.execute(sender, Arrays.copyOfRange(tokens, 1, tokens.length));
        };
        command.setDefaultExecutor(execute);
        command.addSyntax(execute, action);
        command.addSyntax(execute, action, arguments);
        MinecraftServer.getCommandManager().register(command);
    }

    private static void addSuggestions(
            Suggestion suggestion, List<String> values, String prefix) {
        values.stream().filter(value -> value.startsWith(prefix))
                .forEach(value -> suggestion.addEntry(new SuggestionEntry(value)));
    }

    private boolean maySuggestAdmin(CommandSender sender) {
        return isServerSender(sender)
                || sender instanceof Player player && actions.maySuggestAdmin(player);
    }

    private static boolean isServerSender(CommandSender sender) {
        return sender instanceof ConsoleSender || sender instanceof ServerSender;
    }

    private void boss(CommandSender sender, String[] args) {
        if (args.length == 0) {
            bossHelp(sender);
            return;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        if (BOSS_ADMIN.contains(action)) {
            if (sender instanceof Player player) {
                actions.authorizeAdmin(player, () -> bossAdmin(sender, action, args));
            } else if (isServerSender(sender)) {
                bossAdmin(sender, action, args);
            } else send(sender, "challenge_permission");
            return;
        }
        switch (action) {
            case "horologium", "cancel" -> {
                if (args.length != 1) bossHelp(sender);
                else if (sender instanceof Player player) {
                    if (action.equals("horologium")) actions.startHorologium(player);
                    else actions.cancelBoss(player);
                } else send(sender, "player_only");
            }
            default -> bossHelp(sender);
        }
    }

    private void bossAdmin(CommandSender sender, String action, String[] args) {
        switch (action) {
            case "instances", "list" -> {
                if (args.length == 1) list(sender);
                else send(sender, "challenge_boss_admin_usage");
            }
            case "stop" -> {
                if (args.length != 2) send(sender, "challenge_boss_admin_usage");
                else send(sender, actions.stopBoss(args[1])
                        ? "challenge_boss_stopped" : "challenge_boss_stop_missing", args[1]);
            }
            case "teleport" -> teleportToLeader(sender, args);
        }
    }

    private void bossHelp(CommandSender sender) {
        send(sender, "challenge_boss_usage");
        Integer level = actions.horologiumRecommendedLevel();
        if (level != null) send(sender, "challenge_recommended_level", level);
        if (maySuggestAdmin(sender)) send(sender, "challenge_boss_admin_usage");
    }

    private void list(CommandSender sender) {
        List<Active> active = actions.activeChallenges();
        if (active.isEmpty()) {
            send(sender, "challenge_active_empty");
            return;
        }
        send(sender, "challenge_active_count", active.size());
        for (Active challenge : active) {
            String kind = kindLabel(sender, challenge.kind());
            Component line = actions.notice(sender, "challenge_active_line", kind, challenge.description());
            if (sender instanceof Player) {
                String type = challenge.kind().name().toLowerCase(Locale.ROOT);
                line = line.clickEvent(ClickEvent.runCommand("/boss teleport " + type + " " + challenge.id()));
            }
            sender.sendMessage(line);
        }
    }

    private void teleportToLeader(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            send(sender, "player_only");
            return;
        }
        if (args.length != 3) {
            send(sender, "challenge_boss_admin_usage");
            return;
        }
        Kind kind;
        UUID id;
        try {
            kind = Kind.valueOf(args[1].toUpperCase(Locale.ROOT));
            id = UUID.fromString(args[2]);
        } catch (IllegalArgumentException invalid) {
            send(sender, "challenge_active_teleport_failed");
            return;
        }
        if (!actions.teleportToLeader(player, kind, id)) send(sender, "challenge_active_teleport_failed");
    }

    private void dungeon(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            send(sender, "player_only");
            return;
        }
        String action = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "start" -> {
                if (args.length == 2) actions.startDungeon(player, args[1]);
                else send(sender, "challenge_dungeon_usage");
            }
            case "leave" -> {
                if (args.length == 1) actions.leaveDungeon(player);
                else send(sender, "challenge_dungeon_usage");
            }
            case "skip" -> actions.authorizeAdmin(player, () -> {
                if (args.length == 1) actions.skipDungeon(player);
                else send(player, "challenge_dungeon_admin_usage");
            });
            case "emergency" -> emergency(player, args);
            default -> dungeonHelp(player);
        }
    }

    private void dungeonHelp(Player player) {
        send(player, "challenge_dungeon_usage");
        if (maySuggestAdmin(player)) send(player, "challenge_dungeon_admin_usage");
    }

    private void emergency(Player player, String[] args) {
        if (args.length != 4 || !args[1].equalsIgnoreCase("join")) {
            send(player, "challenge_dungeon_usage");
            return;
        }
        UUID sessionId;
        int roomId;
        try {
            sessionId = UUID.fromString(args[2]);
            roomId = Integer.parseInt(args[3]);
        } catch (IllegalArgumentException invalid) {
            send(player, "challenge_emergency_failed");
            return;
        }
        if (!actions.joinEmergency(player, sessionId, roomId)) send(player, "challenge_emergency_failed");
    }

    private void drop(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) send(sender, "player_only");
        else if (args.length != 0) send(sender, "challenge_drop_usage");
        else if (!actions.openDrop(player)) send(sender, "challenge_drop_empty");
    }

    private String kindLabel(CommandSender sender, Kind kind) {
        return actions.message(sender, kind == Kind.BOSS ? "challenge_kind_boss" : "challenge_kind_dungeon");
    }

    private void send(CommandSender sender, String key, Object... args) {
        sender.sendMessage(actions.notice(sender, key, args));
    }

    @FunctionalInterface
    private interface Invocation {
        void execute(CommandSender sender, String[] args);
    }
}
