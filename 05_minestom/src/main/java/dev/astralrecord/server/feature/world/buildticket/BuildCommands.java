package dev.astralrecord.server.feature.world.buildticket;

import static net.minestom.server.command.builder.arguments.ArgumentType.Integer;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.api.BuildTicketApiClient;
import dev.astralrecord.server.infrastructure.api.BuildTicketApiClient.ApplyCommand;
import dev.astralrecord.server.infrastructure.api.BuildTicketApiClient.Bounds;
import dev.astralrecord.server.infrastructure.api.BuildTicketApiClient.RuntimeSyncResult;
import dev.astralrecord.server.infrastructure.api.BuildTicketApiClient.TeleportCommand;
import dev.astralrecord.server.infrastructure.api.BuildTicketApiClient.TicketSummary;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.text.ChatActions;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

/** ビルダー・管理者向けの建築チケットコマンド（/build）。 */
public final class BuildCommands {
    private static final Tag<Byte> WAND_TAG = Tag.Byte("astral_build_wand");
    static final String SELECTION_CHANNEL = "astralrecord:build_selection";
    static final String UI_CHANNEL = "astralrecord:build_ui";
    private static final String TICKET_WEB_BASE_URL = "https://astralrecord.com/Builder/Tickets/";
    private static final String USAGE = "/build <pos1|pos2|clear|wand|ui|tp <ID>|ticket <create [名称]|list|info <ID>|tp <ID>|apply <ID> [版]|rollback <ID>|delete <ID>>>";

    private record Selection(String worldId, Point pos1, Point pos2) {
        Selection withPos1(String world, Point point) {
            return world.equals(worldId) ? new Selection(world, point, pos2) : new Selection(world, point, null);
        }
        Selection withPos2(String world, Point point) {
            return world.equals(worldId) ? new Selection(world, pos1, point) : new Selection(world, null, point);
        }
        Bounds toBounds() {
            if (worldId == null || pos1 == null || pos2 == null) return null;
            return new Bounds(
                    Math.min(pos1.blockX(), pos2.blockX()),
                    Math.min(pos1.blockY(), pos2.blockY()),
                    Math.min(pos1.blockZ(), pos2.blockZ()),
                    Math.max(pos1.blockX(), pos2.blockX()),
                    Math.max(pos1.blockY(), pos2.blockY()),
                    Math.max(pos1.blockZ(), pos2.blockZ()));
        }
    }

    private final Path rollbackDir;
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final AdminCommandAccess access;
    private final BuildTicketApiClient client;
    private final String serverId;
    private final Map<UUID, Selection> selections = new ConcurrentHashMap<>();
    private final AtomicBoolean syncInFlight = new AtomicBoolean();
    private final AtomicBoolean runtimeSyncFailed = new AtomicBoolean();
    private volatile boolean lastReportedNonEmpty = true;
    private volatile List<String> cachedTicketIds = List.of();

    private BuildCommands(Path root, Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess access) {
        this.rollbackDir = root.resolve("data").resolve("build-tickets");
        this.worlds = worlds;
        this.sessions = sessions;
        this.access = access;
        this.client = new BuildTicketApiClient(api);
        this.serverId = api.channelName();
    }

    public static void register(Path root, Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess access) {
        var commands = new BuildCommands(root, worlds, api, sessions, access);
        var manager = MinecraftServer.getCommandManager();
        manager.register(commands.buildCommand());
        // WorldEdit 互換ショートカット（//pos1, //pos2, //1, //2, //wand および /pos1, /pos2, /1, /2）
        manager.register(commands.posShortcut("/pos1", true));
        manager.register(commands.posShortcut("pos1", true));
        manager.register(commands.posShortcut("/1", true));
        manager.register(commands.posShortcut("1", true));
        manager.register(commands.posShortcut("/pos2", false));
        manager.register(commands.posShortcut("pos2", false));
        manager.register(commands.posShortcut("/2", false));
        manager.register(commands.posShortcut("2", false));
        manager.register(commands.wandShortcut("/wand"));
        manager.register(commands.clearShortcut("/sel"));
        manager.register(commands.clearShortcut("/desel"));
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, event -> {
            UUID disconnected = event.getPlayer().getUuid();
            commands.selections.remove(disconnected);
            if (access.cachedBuilder(disconnected)) {
                commands.triggerRuntimeSync(disconnected, true);
            }
        });
        events.addListener(PlayerSpawnEvent.class, event -> {
            Player player = event.getPlayer();
            Instance inst = player.getInstance();
            String currentWorld = inst == null ? null : commands.worlds.id(inst);
            if (currentWorld != null && access.cachedBuilder(player.getUuid())) {
                commands.openModUi(player, "WORLD:" + currentWorld);
                if (event.isFirstSpawn()) {
                    commands.triggerRuntimeSync(null, true);
                }
            }
            Selection sel = commands.selections.get(player.getUuid());
            if (sel == null) {
                commands.sendSelection(player, null);
                return;
            }
            commands.sendSelection(player, sel.worldId().equals(currentWorld) ? sel : null);
        });
        commands.startRuntimeSync();
        events.addListener(PlayerBlockBreakEvent.class, event -> {
            Player player = event.getPlayer();
            if (!isWand(player.getItemInMainHand()) || !access.maySuggestBuilder(player)) return;
            event.setCancelled(true);
            commands.setPos(player, event.getBlockPosition(), true);
        });
        events.addListener(PlayerBlockInteractEvent.class, event -> {
            Player player = event.getPlayer();
            if (!isWand(player.getItemInHand(event.getHand())) || !access.maySuggestBuilder(player)) return;
            event.setCancelled(true);
            event.setBlockingItemUse(true);
            commands.setPos(player, event.getBlockPosition(), false);
        });
    }

    private Command buildCommand() {
        var command = new Command("build");
        command.setCondition(access.conditionBuilder(false));
        command.setDefaultExecutor((sender, context) -> sendUsage(sender));

        command.addSyntax((sender, context) -> runPlayer(sender, player ->
                setPos(player, player.getPosition(), true)), Literal("pos1"));
        command.addSyntax((sender, context) -> runPlayer(sender, player ->
                setPos(player, player.getPosition(), false)), Literal("pos2"));
        command.addSyntax((sender, context) -> runPlayer(sender, this::clearSelection), Literal("clear"));
        command.addSyntax((sender, context) -> runPlayer(sender, this::giveWand), Literal("wand"));
        command.addSyntax((sender, context) -> runPlayer(sender, player ->
                openModUi(player, "OPEN_URL:https://astralrecord.com/Builder/Tickets")), Literal("ui"));
        command.addSyntax((sender, context) -> runPlayer(sender, player ->
                openModUi(player, "OPEN_URL:https://astralrecord.com/Builder/Tickets")), Literal("gui"));
        command.addSyntax((sender, context) -> runPlayer(sender, player ->
                openModUi(player, "OPEN_URL:https://astralrecord.com/Builder/Tickets")), Literal("browser"));

        var ticketId = Word("ticketId");
        ticketId.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !access.maySuggestBuilder(player)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion).toUpperCase(Locale.ROOT);
            for (String id : cachedTicketIds) {
                if (id.toUpperCase(Locale.ROOT).startsWith(prefix)) {
                    suggestion.addEntry(new SuggestionEntry(id));
                }
            }
        });
        var titleArgs = StringArray("title");

        command.addSyntax((sender, context) -> runPlayer(sender, player -> createTicket(player, null)),
                Literal("ticket"), Literal("create"));
        command.addSyntax((sender, context) -> runPlayer(sender, player ->
                createTicket(player, String.join(" ", context.get(titleArgs)))),
                Literal("ticket"), Literal("create"), titleArgs);
        command.addSyntax((sender, context) -> runPlayer(sender, this::listTickets),
                Literal("ticket"), Literal("list"));
        command.addSyntax((sender, context) -> runPlayer(sender, player -> infoTicket(player, context.get(ticketId))),
                Literal("ticket"), Literal("info"), ticketId);
        command.addSyntax((sender, context) -> runPlayer(sender, player -> teleportTicket(player, context.get(ticketId))),
                Literal("ticket"), Literal("tp"), ticketId);
        command.addSyntax((sender, context) -> runPlayer(sender, player -> teleportTicket(player, context.get(ticketId))),
                Literal("tp"), ticketId);
        var revisionArg = Integer("revision").min(1);
        revisionArg.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !access.maySuggestBuilder(player)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            for (int v = 1; v <= 5; v++) {
                String s = java.lang.Integer.toString(v);
                if (s.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(s));
            }
        });
        command.addSyntax((sender, context) -> runPlayer(sender, player -> applyTicket(player, context.get(ticketId), null)),
                Literal("ticket"), Literal("apply"), ticketId);
        command.addSyntax((sender, context) -> runPlayer(sender, player ->
                        applyTicket(player, context.get(ticketId), context.get(revisionArg))),
                Literal("ticket"), Literal("apply"), ticketId, revisionArg);
        command.addSyntax((sender, context) -> runPlayer(sender, player -> rollbackTicket(player, context.get(ticketId))),
                Literal("ticket"), Literal("rollback"), ticketId);
        command.addSyntax((sender, context) -> runPlayer(sender, player -> deleteTicket(player, context.get(ticketId))),
                Literal("ticket"), Literal("delete"), ticketId);
        return command;
    }

    private Command posShortcut(String name, boolean first) {
        var command = new Command(name);
        command.setCondition(access.conditionBuilder(false));
        command.setDefaultExecutor((sender, context) ->
                runPlayer(sender, player -> setPos(player, player.getPosition(), first)));
        return command;
    }

    private Command wandShortcut(String name) {
        var command = new Command(name);
        command.setCondition(access.conditionBuilder(false));
        command.setDefaultExecutor((sender, context) -> runPlayer(sender, this::giveWand));
        return command;
    }

    private Command clearShortcut(String name) {
        var command = new Command(name);
        command.setCondition(access.conditionBuilder(false));
        command.setDefaultExecutor((sender, context) -> runPlayer(sender, this::clearSelection));
        return command;
    }

    private void runPlayer(CommandSender sender, java.util.function.Consumer<Player> action) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("このコマンドはプレイヤーのみ実行できます。", NamedTextColor.RED));
            return;
        }
        access.runBuilder(player, session -> action.accept(player));
    }

    private void setPos(Player player, Point point, boolean first) {
        Instance instance = player.getInstance();
        String worldId = instance == null ? null : worlds.id(instance);
        if (worldId == null) {
            player.sendMessage(Component.text("現在のワールドを特定できません。", NamedTextColor.RED));
            return;
        }
        Selection updated = selections.compute(player.getUuid(), (id, prev) -> {
            Selection base = prev == null ? new Selection(worldId, null, null) : prev;
            return first ? base.withPos1(worldId, point) : base.withPos2(worldId, point);
        });
        String label = first ? "Pos1" : "Pos2";
        player.sendMessage(Component.text(label + " を設定しました: " + worldId + " ("
                + point.blockX() + ", " + point.blockY() + ", " + point.blockZ() + ")", NamedTextColor.GREEN));
        Bounds bounds = updated.toBounds();
        if (bounds != null) {
            long sx = (long) bounds.maxX() - bounds.minX() + 1L;
            long sy = (long) bounds.maxY() - bounds.minY() + 1L;
            long sz = (long) bounds.maxZ() - bounds.minZ() + 1L;
            player.sendMessage(Component.text("選択範囲: " + sx + "×" + sy + "×" + sz
                    + " (" + (sx * sy * sz) + " ブロック)", NamedTextColor.GRAY));
        }
        sendSelection(player, updated);
    }

    private void clearSelection(Player player) {
        selections.remove(player.getUuid());
        sendSelection(player, null);
        player.sendMessage(Component.text("建築選択範囲を解除しました。", NamedTextColor.GRAY));
    }

    private void sendSelection(Player player, Selection selection) {
        try {
            var baos = new ByteArrayOutputStream(25);
            try (var out = new DataOutputStream(baos)) {
                int flags = 0;
                if (selection != null && selection.pos1() != null) flags |= 1;
                if (selection != null && selection.pos2() != null) flags |= 2;
                out.writeByte(flags);
                if ((flags & 1) != 0) {
                    out.writeInt(selection.pos1().blockX());
                    out.writeInt(selection.pos1().blockY());
                    out.writeInt(selection.pos1().blockZ());
                }
                if ((flags & 2) != 0) {
                    out.writeInt(selection.pos2().blockX());
                    out.writeInt(selection.pos2().blockY());
                    out.writeInt(selection.pos2().blockZ());
                }
            }
            player.sendPluginMessage(SELECTION_CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {
            // ByteArrayOutputStream does not throw in practice.
        }
    }

    private void openModUi(Player player, String command) {
        player.sendPluginMessage(UI_CHANNEL, command.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void broadcastTicketsRefresh() {
        byte[] payload = "REFRESH_TICKETS".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            if (access.maySuggestBuilder(p)) {
                p.sendPluginMessage(UI_CHANNEL, payload);
            }
        }
    }

    private void giveWand(Player player) {
        ItemStack wand = ItemStack.builder(Material.WOODEN_AXE)
                .customName(Component.text("建築チケット選択ワンド", NamedTextColor.GOLD))
                .lore(List.of(
                        Component.text("左クリック: Pos1 を設定", NamedTextColor.GRAY),
                        Component.text("右クリック: Pos2 を設定", NamedTextColor.GRAY)))
                .set(WAND_TAG, (byte) 1)
                .build();
        player.getInventory().addItemStack(wand);
        player.sendMessage(Component.text("建築チケット選択ワンドを付与しました。", NamedTextColor.GREEN));
    }

    private void createTicket(Player player, String title) {
        Selection selection = selections.get(player.getUuid());
        Bounds bounds = selection == null ? null : selection.toBounds();
        if (selection == null || bounds == null) {
            player.sendMessage(Component.text("先に /build pos1 と /build pos2 で範囲を選択してください。", NamedTextColor.RED));
            return;
        }
        Instance instance = player.getInstance();
        if (instance == null || !selection.worldId().equals(worlds.id(instance))) {
            player.sendMessage(Component.text("選択したワールド内に移動してから実行してください。", NamedTextColor.RED));
            return;
        }
        byte[] sourceSchem;
        try {
            sourceSchem = SpongeSchematicCodec.exportRegion(instance, bounds);
        } catch (IOException ex) {
            ServerExceptions.report("BuildCommands#createTicket", ex);
            player.sendMessage(Component.text("元地形の書き出しに失敗しました: " + ex.getMessage(), NamedTextColor.RED));
            return;
        }
        var session = sessions.get(player);
        Thread.startVirtualThread(() -> {
            try {
                TicketSummary created = client.createTicket(
                        player.getUuid(), title, selection.worldId(), bounds, SpongeSchematicCodec.DATA_VERSION_26_3, sourceSchem);
                rememberId(created.shortId());
                sessions.onTick(player, session, () -> {
                    String titleLabel = created.title() == null ? "（名称未設定）" : created.title();
                    String ticketUrl = TICKET_WEB_BASE_URL + created.shortId();
                    player.sendMessage(Component.text("建築チケットを作成しました: ", NamedTextColor.GREEN)
                            .append(ChatActions.copyable(
                                    Component.text(created.shortId(), NamedTextColor.YELLOW, TextDecoration.BOLD),
                                    created.shortId()))
                            .append(Component.text(" " + titleLabel, NamedTextColor.WHITE)));
                    player.sendMessage(Component.text("チケット URL: ", NamedTextColor.GRAY)
                            .append(ChatActions.openUrl(
                                    Component.text(ticketUrl, NamedTextColor.AQUA, TextDecoration.UNDERLINED),
                                    ticketUrl)));
                    player.sendMessage(Component.text("Web または Fabric MOD から編集・提出後、以下で反映できます: ", NamedTextColor.GRAY)
                            .append(suggestButton("[反映コマンドを入力]", "/build ticket apply " + created.shortId(), NamedTextColor.AQUA)));
                    openModUi(player, "OPEN_TICKET:" + created.shortId());
                    broadcastTicketsRefresh();
                });
            } catch (IOException ex) {
                ServerExceptions.report("BuildCommands#createTicket", ex);
                sessions.onTick(player, session, () ->
                        player.sendMessage(Component.text("チケット作成に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
            }
        });
    }

    private void listTickets(Player player) {
        var session = sessions.get(player);
        Thread.startVirtualThread(() -> {
            try {
                List<TicketSummary> list = client.listTickets();
                cachedTicketIds = list.stream().map(TicketSummary::shortId).toList();
                sessions.onTick(player, session, () -> {
                    if (list.isEmpty()) {
                        player.sendMessage(Component.text("現在オープン中の建築チケットはありません。", NamedTextColor.GRAY));
                        return;
                    }
                    player.sendMessage(Component.text("=== 建築チケット一覧 (" + list.size() + " 件) ===", NamedTextColor.GOLD));
                    for (TicketSummary item : list) {
                        String name = item.title() == null ? "（名称未設定）" : item.title();
                        player.sendMessage(Component.text("• ", NamedTextColor.GRAY)
                                .append(ChatActions.copyable(
                                        Component.text(item.shortId(), NamedTextColor.YELLOW),
                                        item.shortId()))
                                .append(Component.text(" [" + item.status() + " v" + item.latestRevision() + "] " + name + " ", NamedTextColor.WHITE))
                                .append(runButton("[情報]", "/build ticket info " + item.shortId(), NamedTextColor.YELLOW))
                                .append(Component.text(" "))
                                .append(runButton("[TP]", "/build ticket tp " + item.shortId(), NamedTextColor.GREEN))
                                .append(Component.text(" "))
                                .append(suggestButton("[反映]", "/build ticket apply " + item.shortId(), NamedTextColor.AQUA))
                                .append(Component.text(" "))
                                .append(suggestButton("[削除]", "/build ticket delete " + item.shortId(), NamedTextColor.RED)));
                    }
                });
            } catch (IOException ex) {
                ServerExceptions.report("BuildCommands#listTickets", ex);
                sessions.onTick(player, session, () ->
                        player.sendMessage(Component.text("チケット一覧の取得に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
            }
        });
    }

    private void infoTicket(Player player, String id) {
        var session = sessions.get(player);
        Thread.startVirtualThread(() -> {
            try {
                TicketSummary item = client.getTicket(id);
                sessions.onTick(player, session, () -> {
                    if (item == null) {
                        player.sendMessage(Component.text("チケットが見つかりません: " + id, NamedTextColor.RED));
                        return;
                    }
                    rememberId(item.shortId());
                    String name = item.title() == null ? "（名称未設定）" : item.title();
                    player.sendMessage(Component.text("チケット ", NamedTextColor.GOLD)
                            .append(ChatActions.copyable(
                                    Component.text(item.shortId(), NamedTextColor.YELLOW),
                                    item.shortId()))
                            .append(Component.text(" : " + name, NamedTextColor.GOLD)));
                    player.sendMessage(Component.text("状態: " + item.status() + " / 最新版: v" + item.latestRevision()
                            + " / ワールド: " + item.worldId(), NamedTextColor.WHITE));
                    Bounds b = item.bounds();
                    String ticketUrl = TICKET_WEB_BASE_URL + item.shortId();
                    player.sendMessage(Component.text("範囲: (" + b.minX() + "," + b.minY() + "," + b.minZ()
                            + ") ～ (" + b.maxX() + "," + b.maxY() + "," + b.maxZ() + ") ["
                            + b.sizeX() + "×" + b.sizeY() + "×" + b.sizeZ() + "]", NamedTextColor.GRAY));
                    player.sendMessage(Component.text(String.format(Locale.ROOT,
                            "中心座標: (%.1f, %.1f, %.1f)  ", b.centerX(), b.centerY(), b.centerZ()), NamedTextColor.GRAY)
                            .append(runButton("[中心座標へテレポート]", "/build ticket tp " + item.shortId(), NamedTextColor.GREEN)));
                    player.sendMessage(Component.text("チケット URL: ", NamedTextColor.GRAY)
                            .append(ChatActions.openUrl(
                                    Component.text(ticketUrl, NamedTextColor.AQUA, TextDecoration.UNDERLINED),
                                    ticketUrl)));
                });
            } catch (IOException ex) {
                ServerExceptions.report("BuildCommands#infoTicket", ex);
                sessions.onTick(player, session, () ->
                        player.sendMessage(Component.text("チケット取得に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
            }
        });
    }

    private void teleportTicket(Player player, String id) {
        var session = sessions.get(player);
        Thread.startVirtualThread(() -> {
            try {
                TicketSummary item = client.getTicket(id);
                sessions.onTick(player, session, () -> {
                    if (item == null) {
                        player.sendMessage(Component.text("チケットが見つかりません: " + id, NamedTextColor.RED));
                        return;
                    }
                    rememberId(item.shortId());
                    teleportToTicketCenter(player, item.shortId(), item.worldId(), item.bounds(), false);
                });
            } catch (IOException ex) {
                ServerExceptions.report("BuildCommands#teleportTicket", ex);
                sessions.onTick(player, session, () ->
                        player.sendMessage(Component.text("チケット取得に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
            }
        });
    }

    private void teleportToTicketCenter(Player player, String shortId, String worldId, Bounds bounds, boolean fromWeb) {
        if (!player.isOnline()) return;
        Instance targetInstance = worlds.instance(worldId);
        if (targetInstance == null) {
            player.sendMessage(Component.text("対象ワールドが読み込まれていません: " + worldId, NamedTextColor.RED));
            return;
        }
        Pos current = player.getPosition();
        Pos targetPos = new Pos(bounds.centerX(), bounds.centerY(), bounds.centerZ(), current.yaw(), current.pitch());
        boolean keepFlight = player.getGameMode() == GameMode.CREATIVE;
        String prefix = fromWeb ? "[Web] " : "";
        Component message = Component.text(String.format(Locale.ROOT,
                "%sチケット %s の中心座標（%s: %.1f, %.1f, %.1f）へテレポートしました。",
                prefix, shortId, worldId, targetPos.x(), targetPos.y(), targetPos.z()), NamedTextColor.GREEN);
        if (targetInstance != player.getInstance()) {
            ServerExceptions.observe("BuildCommands#teleportToTicketCenter",
                    player.setInstance(targetInstance, targetPos).thenRun(() -> {
                        if (!player.isOnline()) return;
                        if (keepFlight) {
                            player.setAllowFlying(true);
                            player.setFlying(true);
                        }
                        player.sendMessage(message);
                    }));
            return;
        }
        if (keepFlight) {
            player.setAllowFlying(true);
            player.setFlying(true);
        }
        ServerExceptions.observe("BuildCommands#teleportToTicketCenter", player.teleport(targetPos));
        player.sendMessage(message);
    }

    private void startRuntimeSync() {
        if (!client.isConfigured()) return;
        var task = MinecraftServer.getSchedulerManager().scheduleTask(
                () -> triggerRuntimeSync(null, false),
                TaskSchedule.seconds(1),
                TaskSchedule.seconds(2));
        MinecraftServer.getSchedulerManager().buildShutdownTask(task::cancel);
    }

    private void triggerRuntimeSync(UUID excludeUuid, boolean force) {
        if (!client.isConfigured()) return;
        List<UUID> onlineBuilders = new ArrayList<>();
        for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            if (excludeUuid != null && excludeUuid.equals(p.getUuid())) continue;
            if (access.maySuggestBuilder(p)) {
                onlineBuilders.add(p.getUuid());
            }
        }
        // dev サーバー稼働検知および無人時の AI 自動反映を受け取るため、稼働中は常時軽量ハートビートを送る
        if (!syncInFlight.compareAndSet(false, true)) return;
        Thread.startVirtualThread(() -> {
            try {
                RuntimeSyncResult result = client.syncRuntime(serverId, onlineBuilders);
                runtimeSyncFailed.set(false);
                lastReportedNonEmpty = !onlineBuilders.isEmpty();
                if (result.openTicketShortIds() != null) {
                    cachedTicketIds = result.openTicketShortIds();
                }
                for (TeleportCommand cmd : result.teleportCommands()) {
                    Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(cmd.userUuid());
                    if (target == null || !access.maySuggestBuilder(target)) continue;
                    var session = sessions.get(target);
                    if (session == null) continue;
                    sessions.onTick(target, session, () -> {
                        if (access.maySuggestBuilder(target)) {
                            teleportToTicketCenter(target, cmd.shortId(), cmd.worldId(), cmd.bounds(), true);
                        }
                    });
                }
                for (ApplyCommand cmd : result.applyCommands()) {
                    executeQueuedApply(cmd);
                }
            } catch (IOException failure) {
                // 定期ポーリングのため連続失敗時は初回のみ記録し、次回スケジュールで再試行する。
                if (runtimeSyncFailed.compareAndSet(false, true)) {
                    ServerExceptions.report("BuildCommands#triggerRuntimeSync", failure);
                }
            } finally {
                syncInFlight.set(false);
            }
        });
    }

    private void executeQueuedApply(ApplyCommand cmd) {
        Thread.startVirtualThread(() -> {
            try {
                Instance targetInstance = worlds.instance(cmd.worldId());
                if (targetInstance == null) {
                    safeReportApply(cmd.requestId(), false, 0, 0, 0, "対象ワールドが読み込まれていません: " + cmd.worldId());
                    return;
                }
                byte[] candidate = client.downloadCandidate(cmd.shortId(), cmd.revision());
                if (candidate == null) {
                    safeReportApply(cmd.requestId(), false, 0, 0, 0,
                            "指定リビジョン v" + cmd.revision() + " の候補が見つかりません: " + cmd.shortId());
                    return;
                }
                SpongeSchematicCodec.loadChunksAsync(targetInstance, cmd.bounds()).join();
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    try {
                        byte[] snapshot = SpongeSchematicCodec.exportRegion(targetInstance, cmd.bounds());
                        var result = SpongeSchematicCodec.applyRegion(targetInstance, cmd.bounds(), candidate);
                        rememberId(cmd.shortId());
                        Thread.startVirtualThread(() -> {
                            try {
                                Files.createDirectories(rollbackDir);
                                Files.write(rollbackPath(cmd.shortId()), snapshot);
                            } catch (IOException ex) {
                                ServerExceptions.report("BuildCommands#executeQueuedApply", ex);
                            }
                            try {
                                client.markApplied(cmd.shortId());
                            } catch (IOException ex) {
                                ServerExceptions.report("BuildCommands#executeQueuedApply", ex);
                            }
                            safeReportApply(cmd.requestId(), true,
                                    result.changedBlocks(), result.appliedBlockEntities(), result.appliedEntities(), null);
                        });
                        String tag = "ARCHITECT_AI".equalsIgnoreCase(cmd.sourceLabel()) ? "[AI Architect] " : "[Web] ";
                        Component notice = Component.text(tag + "チケット " + cmd.shortId() + " (v" + cmd.revision()
                                + ") を自動反映しました（変更ブロック: " + result.changedBlocks()
                                + " / BlockEntity: " + result.appliedBlockEntities()
                                + " / 装飾Entity: " + result.appliedEntities() + "） ", NamedTextColor.GREEN)
                                .append(runButton("[中心へTP]", "/build ticket tp " + cmd.shortId(), NamedTextColor.AQUA))
                                .append(Component.text(" "))
                                .append(suggestButton("[元に戻す]", "/build ticket rollback " + cmd.shortId(), NamedTextColor.YELLOW))
                                .append(Component.text(" "))
                                .append(suggestButton("[削除]", "/build ticket delete " + cmd.shortId(), NamedTextColor.RED));
                        for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                            if (access.maySuggestBuilder(p)) {
                                p.sendMessage(notice);
                            }
                        }
                        broadcastTicketsRefresh();
                    } catch (IOException | RuntimeException ex) {
                        ServerExceptions.report("BuildCommands#executeQueuedApply", ex);
                        Thread.startVirtualThread(() ->
                                safeReportApply(cmd.requestId(), false, 0, 0, 0, "反映に失敗しました: " + ex.getMessage()));
                    }
                });
            } catch (IOException | RuntimeException ex) {
                ServerExceptions.report("BuildCommands#executeQueuedApply", ex);
                safeReportApply(cmd.requestId(), false, 0, 0, 0, "自動反映の準備に失敗しました: " + ex.getMessage());
            }
        });
    }

    private void safeReportApply(
            UUID requestId, boolean succeeded, int changedBlocks, int appliedBlockEntities, int appliedEntities, String errorMessage) {
        try {
            client.reportApplyResult(requestId, succeeded, changedBlocks, appliedBlockEntities, appliedEntities, errorMessage);
        } catch (IOException ex) {
            ServerExceptions.report("BuildCommands#safeReportApply", ex);
        }
    }

    private void applyTicket(Player player, String id, Integer revision) {
        var session = sessions.get(player);
        Thread.startVirtualThread(() -> {
            try {
                TicketSummary ticket = client.getTicket(id);
                if (ticket == null) {
                    sessions.onTick(player, session, () ->
                            player.sendMessage(Component.text("チケットが見つかりません: " + id, NamedTextColor.RED)));
                    return;
                }
                int targetRev = revision != null ? revision : ticket.latestRevision();
                byte[] candidate = client.downloadCandidate(ticket.shortId(), revision);
                if (candidate == null) {
                    sessions.onTick(player, session, () ->
                            player.sendMessage(Component.text(
                                    revision != null
                                            ? "指定された版 v" + revision + " が見つかりません: " + ticket.shortId()
                                            : "まだ編集候補が提出されていません: " + ticket.shortId(),
                                    NamedTextColor.RED)));
                    return;
                }
                Instance targetInstance = worlds.instance(ticket.worldId());
                if (targetInstance == null) {
                    sessions.onTick(player, session, () ->
                            player.sendMessage(Component.text("対象ワールドが読み込まれていません: " + ticket.worldId(), NamedTextColor.RED)));
                    return;
                }
                SpongeSchematicCodec.loadChunksAsync(targetInstance, ticket.bounds()).join();
                sessions.onTick(player, session, () -> {
                    try {
                        byte[] snapshot = SpongeSchematicCodec.exportRegion(targetInstance, ticket.bounds());
                        var result = SpongeSchematicCodec.applyRegion(targetInstance, ticket.bounds(), candidate);
                        // ロールバック退避ファイルの書き込みと API ステータス更新は仮想スレッドへ逃がす
                        Thread.startVirtualThread(() -> {
                            try {
                                Files.createDirectories(rollbackDir);
                                Files.write(rollbackPath(ticket.shortId()), snapshot);
                            } catch (IOException ex) {
                                ServerExceptions.report("BuildCommands#applyTicket", ex);
                            }
                            try {
                                client.markApplied(ticket.shortId());
                            } catch (IOException ex) {
                                ServerExceptions.report("BuildCommands#applyTicket", ex);
                            }
                        });
                        rememberId(ticket.shortId());
                        player.sendMessage(Component.text("チケット " + ticket.shortId() + " (v" + targetRev
                                + ") を反映しました（変更ブロック: "
                                + result.changedBlocks() + " / BlockEntity: " + result.appliedBlockEntities()
                                + " / 装飾Entity: " + result.appliedEntities() + "）。", NamedTextColor.GREEN));
                        player.sendMessage(Component.text("問題がなければチケットを削除してください → ", NamedTextColor.YELLOW)
                                .append(suggestButton("[クリックで削除コマンドを入力]", "/build ticket delete " + ticket.shortId(), NamedTextColor.RED))
                                .append(Component.text("  "))
                                .append(suggestButton("[元に戻す]", "/build ticket rollback " + ticket.shortId(), NamedTextColor.AQUA)));
                    } catch (IOException ex) {
                        ServerExceptions.report("BuildCommands#applyTicket", ex);
                        player.sendMessage(Component.text("反映に失敗しました: " + ex.getMessage(), NamedTextColor.RED));
                    }
                });
            } catch (IOException | RuntimeException ex) {
                ServerExceptions.report("BuildCommands#applyTicket", ex);
                sessions.onTick(player, session, () ->
                        player.sendMessage(Component.text("候補の取得に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
            }
        });
    }

    private void rollbackTicket(Player player, String id) {
        var session = sessions.get(player);
        Thread.startVirtualThread(() -> {
            try {
                TicketSummary ticket = client.getTicket(id);
                if (ticket == null) {
                    sessions.onTick(player, session, () ->
                            player.sendMessage(Component.text("チケットが見つかりません: " + id, NamedTextColor.RED)));
                    return;
                }
                Path path = rollbackPath(ticket.shortId());
                if (!Files.exists(path)) {
                    sessions.onTick(player, session, () ->
                            player.sendMessage(Component.text("ロールバック用の退避データが見つかりません: " + ticket.shortId(), NamedTextColor.RED)));
                    return;
                }
                byte[] snapshot = Files.readAllBytes(path);
                sessions.onTick(player, session, () -> {
                    Instance targetInstance = worlds.instance(ticket.worldId());
                    if (targetInstance == null) {
                        player.sendMessage(Component.text("対象ワールドが読み込まれていません: " + ticket.worldId(), NamedTextColor.RED));
                        return;
                    }
                    try {
                        var result = SpongeSchematicCodec.applyRegion(targetInstance, ticket.bounds(), snapshot);
                        player.sendMessage(Component.text("チケット " + ticket.shortId()
                                + " を適用前の状態へ戻しました（復元ブロック: " + result.changedBlocks() + "）。", NamedTextColor.GREEN));
                    } catch (IOException ex) {
                        ServerExceptions.report("BuildCommands#rollbackTicket", ex);
                        player.sendMessage(Component.text("ロールバックに失敗しました: " + ex.getMessage(), NamedTextColor.RED));
                    }
                });
            } catch (IOException ex) {
                ServerExceptions.report("BuildCommands#rollbackTicket", ex);
                sessions.onTick(player, session, () ->
                        player.sendMessage(Component.text("ロールバック処理に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
            }
        });
    }

    private void deleteTicket(Player player, String id) {
        var session = sessions.get(player);
        Thread.startVirtualThread(() -> {
            try {
                TicketSummary existing = client.getTicket(id);
                String targetShortId = existing != null ? existing.shortId() : id.toUpperCase(Locale.ROOT);
                boolean deleted = client.deleteTicket(id);
                if (deleted) {
                    removeCachedId(targetShortId);
                    Files.deleteIfExists(rollbackPath(targetShortId));
                }
                sessions.onTick(player, session, () -> {
                    if (deleted) {
                        player.sendMessage(Component.text("チケット " + targetShortId + " を削除しました。", NamedTextColor.GREEN));
                        broadcastTicketsRefresh();
                    } else {
                        player.sendMessage(Component.text("チケットが見つかりません: " + id, NamedTextColor.RED));
                    }
                });
            } catch (IOException ex) {
                ServerExceptions.report("BuildCommands#deleteTicket", ex);
                sessions.onTick(player, session, () ->
                        player.sendMessage(Component.text("チケットの削除に失敗しました: " + ex.getMessage(), NamedTextColor.RED)));
            }
        });
    }

    private void rememberId(String shortId) {
        if (shortId == null) return;
        List<String> current = cachedTicketIds;
        if (current.contains(shortId)) return;
        List<String> next = new ArrayList<>(current);
        next.add(shortId);
        cachedTicketIds = List.copyOf(next);
    }

    private void removeCachedId(String shortId) {
        List<String> next = cachedTicketIds.stream()
                .filter(item -> !item.equalsIgnoreCase(shortId))
                .toList();
        cachedTicketIds = next;
    }

    private Path rollbackPath(String shortId) {
        String safe = shortId.replaceAll("[^A-Za-z0-9_-]", "_");
        return rollbackDir.resolve(safe + ".rollback.schem");
    }

    private static Component suggestButton(String label, String command, NamedTextColor color) {
        return Component.text(label, color, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.suggestCommand(command));
    }

    private static Component runButton(String label, String command, NamedTextColor color) {
        return Component.text(label, color, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.runCommand(command));
    }

    private static boolean isWand(ItemStack item) {
        return item != null && !item.isAir() && item.hasTag(WAND_TAG);
    }

    private static void sendUsage(CommandSender sender) {
        sender.sendMessage(Component.text("使い方: " + USAGE, NamedTextColor.YELLOW));
    }
}
