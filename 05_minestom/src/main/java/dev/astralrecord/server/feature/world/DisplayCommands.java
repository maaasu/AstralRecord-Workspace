package dev.astralrecord.server.feature.world;

import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.feature.quest.record.RecordVisits;
import dev.astralrecord.server.feature.quest.record.ServerRecords;
import dev.astralrecord.server.feature.quest.record.ServerRecords.RecordsReader;
import dev.astralrecord.server.feature.quest.record.ServerRecords.Type;
import dev.astralrecord.server.feature.world.textdisplay.DisplayDataFile;
import dev.astralrecord.server.feature.world.textdisplay.DisplayLocation;
import dev.astralrecord.server.feature.world.textdisplay.DisplayPlacements;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.instance.InstanceChunkLoadEvent;
import net.minestom.server.event.instance.InstanceChunkUnloadEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

public final class DisplayCommands implements AutoCloseable {
    private static final List<String> TEXT_OPERATIONS = List.of("place", "remove", "list", "reload");
    private static final List<String> RECORD_OPERATIONS = List.of("place", "remove", "list", "refresh");
    private static final List<String> RANKINGS = Arrays.stream(Type.values()).map(Type::id).toList();

    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final AdminCommandAccess admin;
    private final MessageCatalog messages;
    private final DisplayPlacements text;
    private final ServerRecords records;
    private final RecordVisits visits;
    private final EventNode<Event> events = EventNode.all("astral-world-displays");
    private final Map<Player, Block> gateContacts = new ConcurrentHashMap<>();
    private final Command textCommand;
    private final Command recordCommand;
    private volatile boolean closed;

    public static DisplayCommands register(
            Path root, Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess admin, RecordsReader reader) throws IOException {
        return new DisplayCommands(root, worlds, api, sessions, admin, reader);
    }

    private DisplayCommands(Path root, Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess admin, RecordsReader reader)
            throws IOException {
        this.worlds = worlds;
        this.sessions = sessions;
        this.admin = admin;
        var localMessages = api.messages();
        messages = localMessages.withPackagedJapaneseFallback();
        Map<?, ?> settings = Map.of();
        Path legacy = null;
        Path fallback = null;
        try {
            var loaded = DisplayDataFile.readSettings(root.resolve("config/server-displays.yml"));
            if (loaded.get("legacyDirectory") instanceof String configured && !configured.isBlank()) {
                legacy = root.resolve(configured).normalize();
            } else {
                String paperData = System.getenv("DEV2_PAPER_DATA");
                if (paperData != null && !paperData.isBlank()) fallback = root.resolve(paperData).normalize();
                legacy = root.resolve("plugins/AstralRecord");
            }
            settings = loaded;
        } catch (IOException | java.nio.file.InvalidPathException invalid) {
            System.getLogger(DisplayCommands.class.getName()).log(System.Logger.Level.WARNING,
                    "表示設定を読み込めません。旧版の自動取込は行わず、既存のDev2配置で起動します: "
                            + invalid.getMessage());
        }
        text = new DisplayPlacements(this::resolveInstance, dataFile(root, legacy, fallback, "text_displays.yml"),
                false, value -> true, DisplayPlacements::displayText);
        records = new ServerRecords(this::resolveInstance, dataFile(root, legacy, fallback, "server_records.yml"),
                reader, localMessages, refreshInterval(settings), setting(settings, "limit", 10, 1, 20));
        visits = new RecordVisits(worlds, player -> {
            var session = sessions.get(player);
            if (session != null) sessions.scheduleSettingsSave(session, api,
                    () -> sessions.onTick(player, session, () -> send(player, "P_7805")));
        });
        load(text, "固定テキスト表示");
        load(records.placements(), "サーバーレコードの表示");
        textCommand = command("textdisplay", false);
        recordCommand = command("serverrecord", true);
        MinecraftServer.getCommandManager().register(textCommand, recordCommand);
        registerEvents();
        records.start();
    }

    private static DisplayDataFile dataFile(Path root, Path legacy, Path fallback, String name) {
        Path source = legacy != null && fallback != null && Files.notExists(legacy.resolve(name)) ? fallback : legacy;
        return new DisplayDataFile(root, source, name);
    }

    /** マスターで解決名が変わったら、読み込み済みチャンクも再評価する。 */
    public void refreshWorldDisplays() {
        refreshWorldDisplays(text, "固定テキスト");
        refreshWorldDisplays(records.placements(), "サーバーレコード");
    }

    private static void refreshWorldDisplays(DisplayPlacements placements, String name) {
        try {
            placements.showLoaded();
        } catch (RuntimeException failure) {
            System.getLogger(DisplayCommands.class.getName()).log(System.Logger.Level.WARNING,
                    name + "の配置を再評価できませんでした。", failure);
        }
    }

    private static int refreshInterval(Map<?, ?> settings) {
        if (settings.get("refreshIntervalSeconds") instanceof Number number) {
            long interval = number.longValue();
            if (interval >= 5 && interval <= 86_400) return (int) interval;
        }
        return 30;
    }

    private static int setting(Map<?, ?> settings, String key, int fallback, int min, int max) {
        if (!(settings.get(key) instanceof Number number)) return fallback;
        return (int) Math.clamp(number.longValue(), min, max);
    }

    private static void load(DisplayPlacements placements, String name) {
        try {
            placements.reload();
            var report = placements.diagnostics();
            var logger = System.getLogger(DisplayCommands.class.getName());
            if (report.origin() == DisplayDataFile.Origin.MISSING) {
                logger.log(System.Logger.Level.INFO,
                        name + "の配置ファイルがありません。Dev2 の data/ と server-displays.yml の旧版取込先を確認してください。");
            } else {
                logger.log(System.Logger.Level.INFO, "{0}の配置を{1}件読み込みました。取込元: {2}",
                        name, report.placements(),
                        report.origin() == DisplayDataFile.Origin.PAPER_IMPORT ? "旧Paper" : "Dev2");
            }
            if (!report.unresolvedWorlds().isEmpty()) {
                logger.log(System.Logger.Level.WARNING, "{0}の配置先ワールドが未読込です（ワールド名と件数）: {1}",
                        name, report.unresolvedWorlds());
            }
        } catch (IOException invalid) {
            System.err.println(name + "を復元できませんでした。 " + invalid.getMessage());
        }
    }

    private Command command(String name, boolean ranking) {
        var command = new Command(name);
        if (!ranking) command.setCondition(admin.condition(false));
        var action = Word("action");
        action.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player)) return;
            var options = new ArrayList<String>();
            if (ranking) options.addAll(List.of("help", "back"));
            if (admin.maySuggest(player)) {
                options.addAll(ranking ? RECORD_OPERATIONS : TEXT_OPERATIONS);
                if (ranking) options.addAll(RANKINGS);
            }
            suggestAfter(suggestion, 1, options);
        });
        var arguments = StringArray("arguments");
        arguments.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !admin.maySuggest(player)) return;
            String operation = context.get(action);
            if (operation == null) return;
            switch (operation.toLowerCase(Locale.ROOT)) {
                case "place" -> {
                    if (ranking) suggestAfter(suggestion, 2, RANKINGS);
                }
                case "remove" -> {
                    var placements = ranking ? records.placements() : text;
                    var targets = placements.list().stream()
                            .map(placement -> ranking ? placement.id() : DisplayPlacements.removalTarget(placement))
                            .toList();
                    suggestAfter(suggestion, 2, targets);
                }
                default -> {}
            }
        });
        command.setDefaultExecutor((sender, context) -> {
            if (GameCommands.hasTokenCount(context, 1)) execute(sender, ranking, "", new String[0]);
            else usage(sender, ranking ? "server_record_usage" : "text_display_usage");
        });
        command.addSyntax((sender, context) -> execute(sender, ranking, context.get(action), new String[0]), action);
        command.addSyntax((sender, context) -> execute(sender, ranking, context.get(action), context.get(arguments)),
                action, arguments);
        return command;
    }

    private static void suggestAfter(Suggestion suggestion, int words, List<String> options) {
        String input = suggestion.getInput();
        var matcher = java.util.regex.Pattern.compile("\\S+").matcher(input);
        int start = 0;
        for (int word = 0; word < words; word++) {
            if (!matcher.find()) return;
            start = matcher.end();
        }
        while (start < input.length() && Character.isWhitespace(input.charAt(start))) start++;
        String fragment = input.substring(start).replace("\0", "");
        // TabCompletePacket の置換位置には、解析時に除外された先頭の / が含まれる。
        suggestion.setStart(start + 1);
        suggestion.setLength(fragment.length());
        String prefix = fragment.toLowerCase(Locale.ROOT);
        options.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix))
                .distinct().sorted(String.CASE_INSENSITIVE_ORDER)
                .forEach(value -> suggestion.addEntry(new SuggestionEntry(value)));
    }

    public void visitRecordWorld(Player player) {
        if (!closed) travel(player, false);
    }

    private void execute(CommandSender sender, boolean ranking, String action, String[] args) {
        if (closed) return;
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.component("ja", "player_only"));
            return;
        }
        String operation = action.toLowerCase(Locale.ROOT);
        if (ranking && args.length == 0) {
            switch (operation) {
                case "" -> {
                    travel(player, false);
                    return;
                }
                case "back" -> {
                    travel(player, true);
                    return;
                }
                case "help" -> {
                    send(player, "P_7800");
                    return;
                }
                default -> {}
            }
        }
        admin.run(player, session -> {
            if (closed) return;
            try {
                if (ranking) manageRecords(player, operation, args);
                else manageText(player, operation, args);
            } catch (IOException | RuntimeException failure) {
                System.err.println("ワールド表示の操作に失敗しました。 " + failure.getClass().getSimpleName());
                send(player, "display_change_failed");
            }
        });
    }

    private void manageText(Player player, String operation, String[] args) throws IOException {
        switch (operation) {
            case "place" -> {
                if (args.length == 0) {
                    usage(player, "text_display_usage");
                    return;
                }
                String id = args.length == 1 ? null : args[0];
                if (id != null && !DisplayPlacements.validId(id)) {
                    send(player, "P_5774");
                    return;
                }
                var location = location(player);
                if (location == null) return;
                String value = String.join(" ", Arrays.asList(args).subList(id == null ? 0 : 1, args.length))
                        .replace("\\n", "\n");
                var placed = text.place(id, "textdisplay", location, value);
                Pos pos = location.position();
                send(player, "P_5770", Component.text(placed.id()), Component.text(location.world()),
                        coordinate(pos.x()), coordinate(pos.y()), coordinate(pos.z()));
            }
            case "remove" -> {
                if (args.length == 0) {
                    usage(player, "text_display_usage");
                    return;
                }
                String target = String.join(" ", args);
                String id = args.length == 1 ? target : text.list().stream()
                        .filter(placement -> target.equals(DisplayPlacements.removalTarget(placement)))
                        .map(DisplayPlacements.Placement::id).findFirst().orElse(target);
                send(player, text.remove(id) ? "P_5771" : "P_5775", Component.text(target));
            }
            case "list" -> {
                if (args.length != 0) {
                    usage(player, "text_display_usage");
                    return;
                }
                var saved = text.list();
                if (saved.isEmpty()) send(player, "P_5776");
                else send(player, "P_5772", Component.text(saved.size()),
                        Component.join(JoinConfiguration.newlines(), saved.stream()
                                .map(DisplayPlacements::displayText).toList()));
            }
            case "reload" -> {
                if (args.length == 0) send(player, "P_5773", Component.text(text.reload()));
                else usage(player, "text_display_usage");
            }
            default -> usage(player, "text_display_usage");
        }
    }

    private void manageRecords(Player player, String operation, String[] args) throws IOException {
        var placements = records.placements();
        var type = Type.parse(operation);
        if (type != null && args.length == 0) {
            placeRecord(player, placements, type, null);
            return;
        }
        switch (operation) {
            case "place" -> {
                type = args.length == 0 ? null : Type.parse(args[0]);
                if (type == null || args.length > 2) {
                    usage(player, "server_record_usage");
                    return;
                }
                placeRecord(player, placements, type, args.length == 2 ? args[1] : null);
            }
            case "remove" -> {
                if (args.length == 1) {
                    send(player, placements.remove(args[0]) ? "P_7802" : "P_7803", Component.text(args[0]));
                } else usage(player, "server_record_usage");
            }
            case "list" -> {
                if (args.length != 0) {
                    usage(player, "server_record_usage");
                    return;
                }
                var entries = placements.list();
                String labels = entries.stream().map(entry -> entry.id() + " (" + entry.value() + ")")
                        .collect(Collectors.joining(", "));
                send(player, "P_7804", Component.text(entries.size()), Component.text(labels));
            }
            case "refresh" -> {
                if (args.length == 0) {
                    records.refresh();
                    send(player, "P_7806");
                } else usage(player, "server_record_usage");
            }
            default -> usage(player, "server_record_usage");
        }
    }

    private void placeRecord(Player player, DisplayPlacements placements, Type type, String id) throws IOException {
        if (id != null && !DisplayPlacements.validId(id)) {
            send(player, "P_7814");
            return;
        }
        var location = location(player);
        if (location == null) return;
        var placement = placements.place(id, type.id(), location, type.id());
        send(player, "P_7801", messages.component(language(player), type.label()), Component.text(placement.id()));
        records.refresh();
    }

    private void travel(Player player, boolean back) {
        var session = sessions.get(player);
        if (!admin.ready(player, session)) return;
        BooleanSupplier ready = () -> admin.ready(player, session);
        (back ? visits.back(player, ready) : visits.enter(player, ready)).thenAccept(result -> {
            if (result == RecordVisits.Result.NONE) return;
            sessions.onTick(player, session, () -> {
                if (closed) return;
                switch (result) {
                    case NEED_BASE -> send(player, "P_7809");
                    case UNAVAILABLE -> send(player, "P_7808");
                    case CANNOT_SAVE -> send(player, "P_7805");
                    case FAILED -> send(player, "P_7812");
                    case RETURNED -> send(player, "P_7811");
                    case RETURNED_TO_SPAWN -> send(player, "P_7813");
                    case NONE -> {}
                }
            });
        });
    }

    private void registerEvents() {
        events.addListener(InstanceChunkLoadEvent.class, event ->
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    text.chunkLoaded(event.getChunk());
                    records.placements().chunkLoaded(event.getChunk());
                }));
        events.addListener(InstanceChunkUnloadEvent.class, event ->
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    text.chunkUnloaded(event.getChunk());
                    records.placements().chunkUnloaded(event.getChunk());
                }));

        events.addListener(PlayerSpawnEvent.class, event -> {
            var player = event.getPlayer();
            gateContacts.remove(player);
            if (visits.isRecordWorld(event.getInstance())) {
                send(player, "P_7810");
                observeGates(player, player.getPosition());
            }
        });
        events.addListener(PlayerMoveEvent.class, event -> {
            if (event.isCancelled()) return;
            var before = event.getPlayer().getPosition();
            var after = event.getNewPosition();
            if (before.x() != after.x() || before.y() != after.y() || before.z() != after.z()) {
                observeGates(event.getPlayer(), after);
            }
        });
        events.addListener(PlayerDeathEvent.class, event -> discardTravel(event.getPlayer()));
        events.addListener(PlayerDisconnectEvent.class, event -> discardTravel(event.getPlayer()));
        MinecraftServer.getGlobalEventHandler().addChild(events);
    }

    private void discardTravel(Player player) {
        gateContacts.remove(player);
        visits.discard(player);
    }

    private void observeGates(Player player, Pos position) {
        if (closed || !visits.isRecordWorld(player.getInstance())) return;
        Block contact = touchedGate(player, position);
        if (contact == Block.AIR) {
            gateContacts.remove(player);
            return;
        }
        if (gateContacts.put(player, contact) == contact) return;
        var session = sessions.get(player);
        if (session == null) return;
        sessions.onTick(player, session, () -> {
            if (closed || !visits.isRecordWorld(player.getInstance()) || player.isDead()
                    || touchedGate(player, player.getPosition()) != contact) return;
            if (contact == Block.SCULK) {
                travel(player, true);
            } else {
                double yaw = Math.toRadians(player.getPosition().yaw());
                player.setVelocity(new Vec(-25 * Math.sin(yaw), 25, 25 * Math.cos(yaw)));
            }
        });
    }

    private static Block touchedGate(Player player, Pos at) {
        var instance = player.getInstance();
        var bounds = player.getBoundingBox();
        double halfWidth = bounds.width() / 2 + 0.03;
        int minX = (int) Math.floor(at.x() - halfWidth);
        int maxX = (int) Math.floor(at.x() + halfWidth);
        int minY = (int) Math.floor(at.y() - 0.04);
        int maxY = (int) Math.floor(at.y() + bounds.height() - 0.01);
        int minZ = (int) Math.floor(at.z() - halfWidth);
        int maxZ = (int) Math.floor(at.z() + halfWidth);
        boolean emerald = false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                var chunk = instance.getChunk(x >> 4, z >> 4);
                if (chunk == null) continue;
                chunk.lockReadLock();
                try {
                    if (!chunk.isLoaded()) continue;
                    for (int y = minY; y <= maxY; y++) {
                        var block = chunk.getBlock(x, y, z);
                        if (block.compare(Block.SCULK)) return Block.SCULK;
                        emerald |= block.compare(Block.EMERALD_BLOCK);
                    }
                } finally {
                    chunk.unlockReadLock();
                }
            }
        }
        return emerald ? Block.EMERALD_BLOCK : Block.AIR;
    }

    /** 実際にワールド移動を要求する前に、記録ワールドから元の位置へ戻れるようにする。 */
    public boolean allowTravel(Player player, String id) {
        visits.beforeTravel(player, id);
        if (!RecordVisits.WORLD.equals(id) || visits.isRecordWorld(player.getInstance())) return true;
        if (visits.rememberEntry(player)) return true;
        send(player, "P_7805");
        return false;
    }

    private Instance resolveInstance(String stored) {
        String id = worlds.resolve(stored);
        return id == null || !worlds.contains(id) ? null : worlds.instance(id);
    }

    private DisplayLocation location(Player player) {
        String id = player.getInstance() == null ? null : worlds.id(player.getInstance());
        if (id == null) {
            send(player, "world_unavailable");
            return null;
        }
        return new DisplayLocation(worlds.paperWorldName(id), player.getPosition());
    }

    private String language(CommandSender sender) {
        var session = sender instanceof Player player ? sessions.get(player) : null;
        return session == null ? "ja" : session.language;
    }

    private void usage(CommandSender sender, String key) {
        String language = language(sender);
        sender.sendMessage(Component.text(messages.format(language, "command_usage", "usage", messages.text(language, key))));
    }

    private void send(Player player, String key, Component... arguments) {
        messages.sendSystem(player, language(player), key, arguments);
    }

    private static Component coordinate(double value) {
        return Component.text(String.format(Locale.ROOT, "%.2f", value));
    }

    @Override
    public void close() {
        closed = true;
        MinecraftServer.getCommandManager().unregister(textCommand);
        MinecraftServer.getCommandManager().unregister(recordCommand);
        MinecraftServer.getGlobalEventHandler().removeChild(events);
        gateContacts.clear();
        visits.close();
        records.close();
        text.close();
    }
}
