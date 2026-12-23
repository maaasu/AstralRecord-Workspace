package dev.astralrecord.server.feature.world;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import com.google.gson.JsonArray;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.world.admin.AdminWorldTeleportItem;
import dev.astralrecord.server.feature.world.admin.WorldAdminMenu;
import dev.astralrecord.server.feature.world.admin.WorldAdministration;
import dev.astralrecord.server.feature.world.admin.WorldDefinition;
import dev.astralrecord.server.feature.world.admin.WorldTimeArgument;
import dev.astralrecord.server.feature.world.buildticket.TemporaryWorlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** ワールド管理コマンドと管理アイテムのゲーム内入口。 */
public final class WorldAdminCommands {
    private static final System.Logger LOG = System.getLogger(WorldAdminCommands.class.getName());
    private static final String WORLD_USAGE_PROD =
            "/world [list|info <worldId>|tp <worldId>|loaded|reload|time <時刻> [<worldId>]]";
    private static final String WORLD_USAGE_DEV =
            "/world [list|info <worldId>|tp <worldId>|loaded|reload|time <時刻> [<worldId>]|temp <list|create|clone|delete>]";
    private static final String TELEPORT_USAGE = "/wtp <worldId>";
    private final Worlds worlds;
    private final WorldAdministration administration;
    private final TemporaryWorlds temporaryWorlds;
    private final Supplier<List<WorldDefinition>> extraWorldDefinitions;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final AdminCommandAccess access;
    private final MessageCatalog messages;
    private final AtomicBoolean reloading = new AtomicBoolean();

    private WorldAdminCommands(
            Worlds worlds, TemporaryWorlds temporaryWorlds, Supplier<List<WorldDefinition>> extraWorldDefinitions,
            AstralApi api, PlayerSessions sessions,
            AdminCommandAccess access, JsonArray initial, Runnable refreshWorldDisplays) {
        this.worlds = worlds;
        this.temporaryWorlds = temporaryWorlds;
        this.extraWorldDefinitions = extraWorldDefinitions == null ? List::of : extraWorldDefinitions;
        this.sessions = sessions;
        this.api = api;
        messages = api.messages();
        this.access = access;
        administration = new WorldAdministration(worlds, initial, refreshWorldDisplays);
    }

    public static WorldAdministration register(
            Worlds worlds, TemporaryWorlds temporaryWorlds, AstralApi api, PlayerSessions sessions,
            AdminCommandAccess access, JsonArray initial, Runnable refreshWorldDisplays) {
        return register(worlds, temporaryWorlds, List::of, api, sessions, access, initial, refreshWorldDisplays);
    }

    public static WorldAdministration register(
            Worlds worlds, TemporaryWorlds temporaryWorlds, Supplier<List<WorldDefinition>> extraWorldDefinitions,
            AstralApi api, PlayerSessions sessions,
            AdminCommandAccess access, JsonArray initial, Runnable refreshWorldDisplays) {
        var actions = new WorldAdminCommands(worlds, temporaryWorlds, extraWorldDefinitions, api, sessions,
                access, initial, refreshWorldDisplays);
        var clockPeriod = TaskSchedule.tick(WorldAdministration.COMMON_CLOCK_PERIOD);
        MinecraftServer.getSchedulerManager().scheduleTask(actions.administration::tickCommonClock, clockPeriod, clockPeriod);
        MinecraftServer.getCommandManager().register(actions.worldCommand(), actions.teleportCommand(),
                actions.itemCommand());
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerUseItemEvent.class, event -> {
            if (!AdminWorldTeleportItem.matches(event.getItemStack())) return;
            event.setCancelled(true);
            actions.useItem(event.getPlayer(), event.getHand());
        });
        events.addListener(PlayerBlockInteractEvent.class, event -> {
            Player player = event.getPlayer();
            if (!AdminWorldTeleportItem.matches(player.getItemInHand(event.getHand()))) return;
            event.setCancelled(true);
            event.setBlockingItemUse(true);
            actions.useItem(player, event.getHand());
        });
        return actions.administration;
    }

    private Command worldCommand() {
        var command = new Command("world");
        command.setCondition(access.conditionBuilder(false));
        command.setDefaultExecutor(this::execute);
        for (String action : List.of("list", "loaded")) {
            command.addSyntax(this::execute, Literal(action));
        }
        command.addConditionalSyntax(access.condition(false), this::execute, Literal("reload"));
        command.addSyntax(this::execute, Literal("info"),
                suggest("worldId", this::allKnownWorldIds));
        command.addSyntax(this::execute, Literal("tp"), suggest("worldId", administration::loadedNames));
        // HH:MM 表記の ':' が Brigadier の word() で赤字になるため StringArray で受ける。
        var timeArgs = StringArray("time");
        timeArgs.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !access.maySuggestBuilder(player)) return;
            String raw = suggestion.getInput().replace("\0", "");
            String[] completed = raw.stripLeading().split("\\s+", -1);
            String prefix = GameCommands.suggestionPrefix(suggestion);
            if (completed.length == 3) {
                for (String value : WorldTimeArgument.completions()) {
                    if (value.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(value));
                }
            } else if (completed.length == 4) {
                for (String name : administration.loadedNames()) {
                    if (name.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(name));
                }
            }
        });
        command.addSyntax(this::execute, Literal("time"), timeArgs);
        if (temporaryWorlds != null && temporaryWorlds.isEnabled()) {
            command.addSyntax(this::execute, Literal("temp"), Literal("list"));
            var genType = suggest("type", () -> List.of("superflat", "void", "noise"));
            command.addSyntax(this::execute, Literal("temp"), Literal("create"), genType);
            command.addSyntax(this::execute, Literal("temp"), Literal("create"), genType, StringArray("name"));
            command.addSyntax(this::execute, Literal("temp"), Literal("clone"),
                    suggest("sourceId", this::tempWorldIds), StringArray("newName"));
            command.addSyntax(this::execute, Literal("temp"), Literal("delete"),
                    suggest("worldId", this::tempWorldIds));
        }
        return command;
    }

    private Iterable<String> allKnownWorldIds() {
        Set<String> ids = new LinkedHashSet<>(administration.catalog().keySet());
        for (WorldDefinition extra : extraWorldDefinitions.get()) {
            ids.add(extra.id());
        }
        if (temporaryWorlds != null && temporaryWorlds.isEnabled()) {
            temporaryWorlds.listMetas().forEach(m -> ids.add(m.worldId()));
        }
        return ids;
    }

    private WorldDefinition findExtraDefinition(String id) {
        for (WorldDefinition extra : extraWorldDefinitions.get()) {
            if (extra.id().equalsIgnoreCase(id)) return extra;
        }
        return null;
    }

    private Iterable<String> tempWorldIds() {
        if (temporaryWorlds == null || !temporaryWorlds.isEnabled()) return List.of();
        return temporaryWorlds.listMetas().stream().map(TemporaryWorlds.TempWorldMeta::worldId).toList();
    }

    private Command teleportCommand() {
        var command = new Command("wtp");
        command.setCondition(access.conditionBuilder(false));
        command.setDefaultExecutor(this::execute);
        command.addSyntax(this::execute, suggest("worldId", administration::loadedNames));
        return command;
    }

    private Command itemCommand() {
        var command = new Command("adminitem");
        command.setCondition(access.conditionBuilder(false));
        command.setDefaultExecutor(this::execute);
        return command;
    }

    private ArgumentWord suggest(String argument, Supplier<? extends Iterable<String>> names) {
        var word = Word(argument);
        word.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !access.maySuggestBuilder(player)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            for (String name : names.get()) {
                if (name.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(name));
            }
        });
        return word;
    }

    private void execute(CommandSender sender, CommandContext context) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.system("ja", "player_only"));
            return;
        }
        String[] args = context.getInput().strip().split("\\s+");
        String commandName = context.getCommandName().toLowerCase(Locale.ROOT);
        boolean adminOnly = "world".equals(commandName) && args.length >= 2 && "reload".equalsIgnoreCase(args[1]);
        java.util.function.Consumer<Session> action = session -> {
            switch (commandName) {
                case "world" -> world(player, session, args);
                case "wtp" -> {
                    if (args.length == 2) teleport(player, session, args[1]);
                    else usage(player, session, TELEPORT_USAGE);
                }
                case "adminitem" -> {
                    if (args.length == 1) giveItem(player, session);
                    else usage(player, session, "/adminitem");
                }
            }
        };
        if (adminOnly) access.run(player, action);
        else access.runBuilder(player, action);
    }

    private String worldUsage() {
        return temporaryWorlds != null && temporaryWorlds.isEnabled() ? WORLD_USAGE_DEV : WORLD_USAGE_PROD;
    }

    private void world(Player player, Session session, String[] args) {
        if (args.length == 1) {
            openMenu(player, session);
            return;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "list" -> {
                if (args.length == 2) list(player, session);
                else usage(player, session, worldUsage());
            }
            case "info" -> {
                if (args.length == 3) info(player, session, args[2]);
                else usage(player, session, worldUsage());
            }
            case "tp" -> {
                if (args.length == 3) teleport(player, session, args[2]);
                else usage(player, session, worldUsage());
            }
            case "loaded" -> {
                if (args.length == 2) send(player, session, "P_5762",
                        Component.text(String.join(", ", administration.loadedNames())));
                else usage(player, session, worldUsage());
            }
            case "reload" -> {
                if (args.length == 2) reload(player, session);
                else usage(player, session, worldUsage());
            }
            case "time" -> time(player, session, args);
            case "temp" -> temp(player, session, args);
            default -> usage(player, session, worldUsage());
        }
    }

    private void temp(Player player, Session session, String[] args) {
        if (temporaryWorlds == null || !temporaryWorlds.isEnabled()) {
            player.sendMessage(Component.text("テンポラリワールド機能は Dev 環境でのみ利用できます。", NamedTextColor.RED));
            return;
        }
        if (args.length < 3) {
            usage(player, session, "/world temp <list|create [superflat|void|noise] <名称>|clone <元ID> <新名称>|delete <ID>>");
            return;
        }
        switch (args[2].toLowerCase(Locale.ROOT)) {
            case "list" -> {
                var list = temporaryWorlds.listMetas();
                if (list.isEmpty()) {
                    player.sendMessage(Component.text("テンポラリワールドはまだ作成されていません。", NamedTextColor.GRAY));
                    return;
                }
                player.sendMessage(Component.text("=== テンポラリワールド一覧 (" + list.size() + " 件) ===", NamedTextColor.GOLD));
                for (var meta : list) {
                    player.sendMessage(Component.text("• " + meta.worldId() + " : " + meta.displayName()
                            + " [" + meta.generatorType() + " / " + meta.dimension() + "]", NamedTextColor.WHITE));
                }
            }
            case "create" -> {
                if (args.length < 4) {
                    usage(player, session, "/world temp create [superflat|void|noise] <名称>");
                    return;
                }
                String maybeType = args[3].toUpperCase(Locale.ROOT);
                String genType = List.of("SUPERFLAT", "VOID", "NOISE").contains(maybeType) ? maybeType : "SUPERFLAT";
                int nameStart = List.of("SUPERFLAT", "VOID", "NOISE").contains(maybeType) ? 4 : 3;
                if (args.length <= nameStart) {
                    usage(player, session, "/world temp create [superflat|void|noise] <名称>");
                    return;
                }
                String displayName = String.join(" ", java.util.Arrays.copyOfRange(args, nameStart, args.length));
                player.sendMessage(Component.text("テンポラリワールド「" + displayName + "」を作成中...", NamedTextColor.GRAY));
                Thread.startVirtualThread(() -> {
                    try {
                        var created = temporaryWorlds.create(new TemporaryWorlds.CreateSpec(
                                null, displayName, "", genType, "OVERWORLD", null, "CLASSIC", null, null,
                                false, 6000, "CLEAR", null, null, null));
                        sessions.onTick(player, session, () -> {
                            player.sendMessage(Component.text("テンポラリワールドを作成しました: " + created.displayName()
                                    + " (" + created.worldId() + ")", NamedTextColor.GREEN));
                            teleport(player, session, created.worldId());
                        });
                    } catch (IOException | RuntimeException ex) {
                        ServerExceptions.report("WorldAdminCommands#tempCreate", ex);
                        sessions.onTick(player, session, () ->
                                player.sendMessage(Component.text("作成に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
                    }
                });
            }
            case "clone" -> {
                if (args.length < 5) {
                    usage(player, session, "/world temp clone <元ID> <新名称>");
                    return;
                }
                String sourceId = args[3];
                String newName = String.join(" ", java.util.Arrays.copyOfRange(args, 4, args.length));
                player.sendMessage(Component.text("テンポラリワールド " + sourceId + " を複製中...", NamedTextColor.GRAY));
                Thread.startVirtualThread(() -> {
                    try {
                        var cloned = temporaryWorlds.cloneWorld(sourceId, null, newName);
                        sessions.onTick(player, session, () ->
                                player.sendMessage(Component.text("複製しました: " + cloned.displayName()
                                        + " (" + cloned.worldId() + ")", NamedTextColor.GREEN)));
                    } catch (IOException | RuntimeException ex) {
                        ServerExceptions.report("WorldAdminCommands#tempClone", ex);
                        sessions.onTick(player, session, () ->
                                player.sendMessage(Component.text("複製に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
                    }
                });
            }
            case "delete" -> {
                if (args.length != 4) {
                    usage(player, session, "/world temp delete <ID>");
                    return;
                }
                String targetId = args[3];
                Thread.startVirtualThread(() -> {
                    try {
                        boolean ok = temporaryWorlds.delete(targetId);
                        sessions.onTick(player, session, () -> player.sendMessage(ok
                                ? Component.text("テンポラリワールドを削除しました: " + targetId, NamedTextColor.GREEN)
                                : Component.text("対象のテンポラリワールドが見つかりません: " + targetId, NamedTextColor.RED)));
                    } catch (IOException | RuntimeException ex) {
                        ServerExceptions.report("WorldAdminCommands#tempDelete", ex);
                        sessions.onTick(player, session, () ->
                                player.sendMessage(Component.text("削除に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
                    }
                });
            }
            default -> usage(player, session, "/world temp <list|create|clone|delete>");
        }
    }

    private void list(Player player, Session session) {
        var catalog = administration.catalog();
        List<WorldDefinition> all = new ArrayList<>(catalog.values());
        for (WorldDefinition extra : extraWorldDefinitions.get()) {
            if (!catalog.containsKey(extra.id())) all.add(extra);
        }
        if (all.isEmpty()) {
            send(player, session, "P_5751");
            return;
        }
        send(player, session, "P_5752", Component.text(all.size()));
        for (var definition : all) {
            send(player, session, "P_5753", Component.text(definition.id()), definition.display(),
                    label(session, definition.category().labelKey()), enabled(session, definition.instanceEnabled()));
        }
    }

    private void info(Player player, Session session, String name) {
        String id = administration.commandId(name);
        var definition = administration.catalog().get(id);
        if (definition == null) {
            definition = findExtraDefinition(id);
        }
        if (definition == null && temporaryWorlds != null) {
            definition = temporaryWorlds.findDefinition(id);
        }
        if (definition == null) {
            send(player, session, "P_5754", Component.text(name));
            return;
        }
        send(player, session, "P_5755", definition.display(), Component.text(definition.id()));
        send(player, session, "P_5756", label(session, definition.category().labelKey()),
                Component.text(definition.baseWorldPath()), Component.text(definition.instanceRootPath()));
        send(player, session, "P_5757", enabled(session, definition.autoLoad()),
                enabled(session, definition.instanceEnabled()), Component.text(definition.maxPlayers()));
        send(player, session, "P_5758", allowed(session, definition.allowBlockBreak()),
                allowed(session, definition.allowBlockPlace()), allowed(session, definition.allowMobSpawn()));
        send(player, session, "P_5759", WorldDefinition.colored(definition.description()));
        var spawn = definition.spawn();
        send(player, session, "world_info_spawn",
                Component.text(spawn.x()), Component.text(spawn.y()), Component.text(spawn.z()),
                Component.text(spawn.yaw()), Component.text(spawn.pitch()));
    }

    private void teleport(Player player, Session session, String name) {
        String id = administration.commandId(name);
        var definition = administration.catalog().get(id);
        if (definition == null) {
            definition = findExtraDefinition(id);
        }
        if (definition == null && temporaryWorlds != null) {
            definition = temporaryWorlds.findDefinition(id);
        }
        final var resolvedDefinition = definition;
        if (!worlds.contains(id)) {
            send(player, session, resolvedDefinition == null ? "P_5754" : "P_5760", Component.text(name));
            return;
        }
        var instance = worlds.instance(id);
        worlds.travelToDefaultSpawn(player, id, true).whenComplete((unused, error) -> {
            if (error != null) {
                Throwable cause = error instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : error;
                if (!(cause instanceof CancellationException)) {
                    ServerExceptions.report("WorldAdminCommands#teleport", cause);
                }
            }
            sessions.onTick(player, session, () -> {
                if (!access.ready(player, session)) return;
                if (error == null && player.getInstance() == instance) {
                    send(player, session, "P_5761", resolvedDefinition == null ? Component.text(id) : resolvedDefinition.display());
                } else {
                    send(player, session, "P_5766", Component.text(id), Component.text(id));
                }
            });
        });
    }

    private void reload(Player player, Session session) {
        if (!reloading.compareAndSet(false, true)) {
            send(player, session, "request_pending");
            return;
        }
        if (!sessions.submit(session, () -> readReload(player, session))) {
            reloading.set(false);
            send(player, session, "request_pending");
        }
    }

    private void readReload(Player player, Session session) {
        WorldAdministration.Reload prepared = null;
        try {
            if (access.ready(player, session)) prepared = administration.prepare(api.worldDefinitions());
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "ワールドマスターを再読み込みできませんでした。", failure);
        }
        var result = prepared;
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            try {
                if (!access.ready(player, session)) return;
                if (result == null) {
                    send(player, session, "world_reload_failed");
                    return;
                }
                administration.apply(result);
                send(player, session, "P_5763", Component.text(result.catalog().size()));
            } finally {
                reloading.set(false);
            }
        });
    }

    private void time(Player player, Session session, String[] args) {
        if (args.length < 3 || args.length > 4) {
            send(player, session, "P_5782");
            return;
        }
        var ticks = WorldTimeArgument.parse(args[2]);
        if (ticks.isEmpty()) {
            send(player, session, "P_5783");
            return;
        }
        String id = args.length == 3 ? worlds.id(player.getInstance()) : administration.commandId(args[3]);
        if (id == null || !worlds.contains(id)) {
            send(player, session, "P_5784", args.length == 3 ? label(session, "world_current") : Component.text(args[3]));
        } else if (!administration.hasClock(id)) {
            send(player, session, "P_5785", Component.text(id));
        } else {
            administration.setTime(id, ticks.getAsInt());
            if (administration.usesCommonClock(id)) send(player, session, "P_5786", Component.text(ticks.getAsInt()));
            else send(player, session, "P_5787", Component.text(id), Component.text(ticks.getAsInt()));
        }
    }

    private void giveItem(Player player, Session session) {
        int slot = AdminWorldTeleportItem.give(player, messages, session.language);
        if (slot < 0) send(player, session, "world_admin_item_full");
        else send(player, session, "world_admin_item_given", Component.text(slot + 1));
    }

    private void useItem(Player player, PlayerHand hand) {
        var previous = BedrockInventoryBridge.page(player.getOpenInventory());
        access.runBuilder(player, session -> {
            if (BedrockInventoryBridge.page(player.getOpenInventory()) == previous
                    && AdminWorldTeleportItem.matches(player.getItemInHand(hand))) {
                openMenu(player, session);
            }
        });
    }

    private void openMenu(Player player, Session session) {
        var catalog = administration.catalog();
        List<WorldDefinition> all = new ArrayList<>(catalog.values());
        for (WorldDefinition extra : extraWorldDefinitions.get()) {
            if (!catalog.containsKey(extra.id())) all.add(extra);
        }
        if (temporaryWorlds != null && temporaryWorlds.isEnabled()) {
            all.addAll(temporaryWorlds.definitions());
        }
        new WorldAdminMenu(player, messages, session.language, all,
                worlds::contains, (menu, id) -> access.runBuilder(player, current -> {
                    if (BedrockInventoryBridge.page(player.getOpenInventory()) != menu) return;
                    if (!worlds.contains(id)) {
                        send(player, current, "P_5760", Component.text(id));
                        return;
                    }
                    player.closeInventory();
                    teleport(player, current, id);
                })).open();
    }

    private Component label(Session session, String key) {
        return messages.component(session.language, key);
    }

    private Component enabled(Session session, boolean value) {
        return label(session, value ? "P_6704" : "P_6705");
    }

    private Component allowed(Session session, boolean value) {
        return label(session, value ? "P_6706" : "P_6707");
    }

    private void usage(Player player, Session session, String value) {
        messages.sendSystemColored(player, session.language, "command_usage", "usage", value);
    }

    private void send(Player player, Session session, String key, Component... values) {
        messages.sendSystem(player, session.language, key, values);
    }
}
