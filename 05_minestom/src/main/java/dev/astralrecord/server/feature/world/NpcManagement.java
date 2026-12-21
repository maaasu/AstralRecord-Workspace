package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;

/** Dev 配置 API とロード済みのワールドを接続する NPC 管理。 */
public final class NpcManagement implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(NpcManagement.class.getName());

    private final AstralApi api;
    private final Worlds worlds;
    private final MessageCatalog messages;
    private final Predicate<Player> admin;
    private final Predicate<Player> adminMode;
    private final BiConsumer<Player, Runnable> authorize;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("dev-npc-management").daemon(true).factory());
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile boolean closed;
    private volatile Map<String, Template> templates;
    private volatile Set<String> placedIds;

    private record Template(String id, String name, String entityType) {}
    private record Outcome(JsonObject snapshot, int removed, boolean unchanged) {}
    private static final class OccupiedLocation extends IOException {}

    public NpcManagement(AstralApi api, Worlds worlds, JsonObject bootstrap, MessageCatalog messages,
                         Predicate<Player> admin, Predicate<Player> adminMode,
                         BiConsumer<Player, Runnable> authorize) {
        this.api = api;
        this.worlds = worlds;
        this.messages = messages;
        this.admin = admin;
        this.adminMode = adminMode;
        this.authorize = authorize;
        templates = templates(bootstrap);
        placedIds = placedIds(bootstrap);
    }

    public Command command() {
        var command = new Command("npc");
        command.setCondition((sender, input) ->
                sender instanceof Player player && (input != null || admin.test(player)));
        command.setDefaultExecutor((sender, context) -> authorized(sender, player -> send(player, "npc_usage")));
        command.addSyntax((sender, context) -> authorized(sender, player -> {
            if (validLength(context, 1, player)) send(player, "P_5716", worlds.npcPlacementCount());
        }), Literal("list"));
        command.addSyntax((sender, context) -> authorized(sender, player -> {
            if (validLength(context, 1, player)) {
                submit(player, "reload", null, () -> new Outcome(api.worldPlacements(), 0, false));
            }
        }), Literal("reload"));

        // 日本語名や全角・半角括弧、':' を含む NPC 指定が Brigadier の word() で赤字になるため StringArray で受ける。
        var placeArgs = StringArray("npcId");
        var removeId = StringArray("placedNpcId");
        suggest(placeArgs, false);
        suggest(removeId, true);
        command.addSyntax((sender, context) -> authorized(sender, player -> {
            String[] tokens = context.get(placeArgs);
            if (tokens.length == 1 && validLength(context, 2, player)) {
                place(player, tokens[0], player.getPosition());
                return;
            }
            if (tokens.length == 4 && validLength(context, 5, player)) {
                try {
                    double x = Double.parseDouble(tokens[1]);
                    double y = Double.parseDouble(tokens[2]);
                    double z = Double.parseDouble(tokens[3]);
                    place(player, tokens[0], player.getPosition().withCoord(x, y, z));
                } catch (NumberFormatException invalid) {
                    send(player, "P_5717");
                }
                return;
            }
            send(player, "npc_usage");
        }), Literal("place"), placeArgs);
        command.addSyntax((sender, context) -> authorized(sender, player -> {
            if (validLength(context, 2, player)) remove(player, String.join(" ", context.get(removeId)));
        }), Literal("remove"), removeId);
        return command;
    }

    /** 配置 API の同じ世代から、管理コマンドで表示する候補を準備する。 */
    public Runnable prepareMetadata(JsonObject state) {
        var nextTemplates = templates(state);
        var nextPlaced = placedIds(state);
        return () -> {
            templates = nextTemplates;
            placedIds = nextPlaced;
        };
    }

    private boolean validLength(CommandContext context, int arguments, Player player) {
        String[] words = context.getInput().strip().split("\\s+");
        int prefix = words[0].equalsIgnoreCase("mob") ? 2 : 1;
        if (words.length == prefix + arguments) return true;
        send(player, "npc_usage");
        return false;
    }

    private void suggest(Argument<?> argument, boolean placed) {
        argument.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !writeAllowedQuietly(player)) return;
            String input = suggestion.getInput();
            String cleaned = input.replace("\0", "").stripLeading();
            String[] words = cleaned.split("\\s+", -1);
            int prefixTokens = words[0].equalsIgnoreCase("mob") ? 2 : 1;
            if (words.length > prefixTokens + 2) return;
            int start = input.lastIndexOf(' ') + 1;
            String partial = input.substring(start).replace("\0", "");
            suggestion.setStart(start + 1);
            suggestion.setLength(partial.length());
            Set<String> available = placed ? placedIds : templates.keySet();
            templates.values().stream().filter(template -> available.contains(template.id))
                    .flatMap(template -> selectors(template.id, template.name).stream())
                    .distinct().sorted()
                    .filter(value -> value.toLowerCase(Locale.ROOT).startsWith(partial.toLowerCase(Locale.ROOT)))
                    .map(SuggestionEntry::new).forEach(suggestion::addEntry);
        });
    }

    private void place(Player player, String selector, Pos position) {
        if (!writeAllowed(player)) return;
        Template template = resolve(selector);
        if (template == null) {
            send(player, "P_5703", selector);
            return;
        }
        String worldId = worlds.worldId(player.getInstance());
        if (worldId == null) {
            send(player, "P_6422");
            return;
        }
        if (!validPosition(position)) {
            send(player, "P_6428");
            return;
        }
        String worldName = worlds.worldName(worldId);
        submit(player, "place", template.id, () -> {
            JsonObject previous = api.worldPlacements();
            JsonObject existing = atLocation(previous, worldId, worldName, position);
            if (existing != null) {
                if (template.id.equals(existing.get("templateId").getAsString())
                        && existing.get("yaw").getAsFloat() == position.yaw()
                        && existing.get("pitch").getAsFloat() == position.pitch()) {
                    return new Outcome(previous, 0, true);
                }
                throw new OccupiedLocation();
            }
            worlds.prepareNpc(worldId, position, template.entityType);
            verifyAuthority(player, true);
            var row = placement(template.id, worldId, worldName, position);
            var saved = api.saveNpcPlacement(previous.get("revision").getAsString(), row);
            return new Outcome(saved, 0, false);
        }, template.id, worldName, decimal(position.x()), decimal(position.y()), decimal(position.z()));
    }

    private void remove(Player player, String selector) {
        if (!writeAllowed(player)) return;
        Template template = resolve(selector);
        if (template == null) {
            send(player, "P_5703", selector);
            return;
        }
        submit(player, "remove", template.id, () -> {
            JsonObject previous = api.worldPlacements();
            verifyAuthority(player, true);
            var result = api.removeNpcPlacements(previous, template.id);
            return new Outcome(result.snapshot(), result.count(), false);
        });
    }

    @FunctionalInterface
    private interface Operation {
        Outcome run() throws IOException;
    }

    private void submit(Player player, String action, String id, Operation operation, Object... placeResult) {
        if (closed || !busy.compareAndSet(false, true)) {
            send(player, "npc_busy");
            return;
        }
        if ("place".equals(action)) send(player, "P_6426", id);
        if ("remove".equals(action)) send(player, "P_6427", id);
        try {
            worker.execute(ApiConnectionStatus.forSender(player, () -> {
                boolean saved = false;
                try {
                    verifyAuthority(player, id != null);
                    Outcome outcome = operation.run();
                    saved = "place".equals(action) && !outcome.unchanged() || outcome.removed() > 0;
                    boolean committed = saved;
                    var state = api.npcState(outcome.snapshot(), worlds.names());
                    var npcs = state.getAsJsonArray("npcs");
                    var publishMetadata = prepareMetadata(state);
                    long revision = outcome.snapshot().get("revision").getAsLong();
                    worlds.prepareNpcs(npcs);
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        try {
                            if (closed) return;
                            worlds.replaceNpcs(revision, npcs);
                            publishMetadata.run();
                            switch (action) {
                                case "place" -> send(player, outcome.unchanged() ? "npc_already_placed" : "P_5718", placeResult);
                                case "remove" -> {
                                    if (outcome.removed() > 0) send(player, "P_5726", id, outcome.removed());
                                    else send(player, "P_5727", id);
                                }
                                default -> send(player, "P_5715", worlds.npcPlacementCount());
                            }
                        } catch (RuntimeException failure) {
                            LOG.log(System.Logger.Level.WARNING, "NPC 配置をゲーム内に反映できません", failure);
                            if (committed) send(player, "P_6425", id);
                            else send(player, "npc_reload_failed");
                        } finally {
                            busy.set(false);
                        }
                    });
                } catch (AstralApi.SnapshotConflict conflict) {
                    finish(player, "P_6423");
                } catch (OccupiedLocation occupied) {
                    finish(player, "npc_location_occupied");
                } catch (SecurityException denied) {
                    finish(player, "npc_denied");
                } catch (IOException | RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING, "NPC 配置の処理に失敗しました", failure);
                    if (id == null) finish(player, "npc_reload_failed");
                    else finish(player, saved ? "P_6425" : "P_6424", id);
                }
            }));
        } catch (RejectedExecutionException stopped) {
            // サーバー停止中の実行拒否は無視する。
            busy.set(false);
        }
    }

    private void finish(Player player, String key, Object... values) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            busy.set(false);
            if (!closed) send(player, key, values);
        });
    }

    private void authorized(CommandSender sender, Consumer<Player> action) {
        if (sender instanceof Player player) authorize.accept(player, () -> action.accept(player));
    }

    private void verifyAuthority(Player player, boolean writing) {
        if (closed || !player.isOnline() || !admin.test(player) || writing && !adminMode.test(player)) {
            throw new SecurityException("NPC 配置の実行権限を確認できません");
        }
    }

    private boolean writeAllowedQuietly(Player player) {
        return admin.test(player) && adminMode.test(player) && api.canWriteWorldPlacements();
    }

    private boolean writeAllowed(Player player) {
        if (!adminMode.test(player)) {
            send(player, "P_5719");
            return false;
        }
        if (!api.canWriteWorldPlacements()) {
            send(player, api.placementsReadOnly() ? "P_6430" : "P_6416");
            return false;
        }
        return true;
    }

    private Template resolve(String selector) {
        var exact = templates.get(selector);
        if (exact != null) return exact;
        for (Template template : templates.values()) {
            if (template.id.equalsIgnoreCase(selector)) return template;
        }
        return templates.values().stream()
                .sorted(Comparator.comparing(Template::id))
                .filter(template -> matches(selector, template.id, template.name)).findFirst().orElse(null);
    }

    static List<String> selectors(String id, String name) {
        var text = LegacyComponentSerializer.legacyAmpersand().deserialize(name.replace('§', '&'));
        String display = PlainTextComponentSerializer.plainText().serialize(text).strip().replaceAll("\\s+", "");
        return display.isEmpty() || display.equals(id) ? List.of(id) : List.of(id, display, id + "（" + display + "）");
    }

    static boolean matches(String selector, String id, String name) {
        String normalized = selector.replace('(', '（').replace(')', '）');
        return selectors(id, name).stream().anyMatch(value -> value.equalsIgnoreCase(normalized));
    }

    private static Map<String, Template> templates(JsonObject state) {
        Map<String, Template> result = new LinkedHashMap<>();
        for (var entry : state.getAsJsonArray("npc_templates")) {
            var row = entry.getAsJsonObject();
            String id = row.get("id").getAsString();
            result.put(id, new Template(id, row.get("name").getAsString(), row.get("entityType").getAsString()));
        }
        return Map.copyOf(result);
    }

    private static Set<String> placedIds(JsonObject state) {
        Set<String> ids = new LinkedHashSet<>();
        for (var entry : state.getAsJsonArray("npcs")) ids.add(entry.getAsJsonObject().get("template").getAsString());
        return Set.copyOf(ids);
    }

    private static JsonObject placement(String template, String worldId, String worldName, Pos pos) {
        JsonObject row = new JsonObject();
        row.addProperty("placementId", UUID.randomUUID().toString());
        row.addProperty("kind", "npc");
        row.addProperty("templateId", template);
        row.addProperty("worldId", worldId);
        row.addProperty("worldName", worldName);
        row.addProperty("x", pos.x());
        row.addProperty("y", pos.y());
        row.addProperty("z", pos.z());
        row.addProperty("yaw", pos.yaw());
        row.addProperty("pitch", pos.pitch());
        row.addProperty("enabled", true);
        return row;
    }

    private static JsonObject atLocation(JsonObject snapshot, String worldId, String worldName, Pos position) {
        for (var entry : snapshot.getAsJsonArray("placements")) {
            JsonObject row = entry.getAsJsonObject();
            if (!"npc".equals(row.get("kind").getAsString()) || !row.get("enabled").getAsBoolean()) continue;
            if (!worldId.equals(row.get("worldId").getAsString()) && !worldName.equals(row.get("worldName").getAsString())) continue;
            if (row.get("x").getAsDouble() == position.x() && row.get("y").getAsDouble() == position.y()
                    && row.get("z").getAsDouble() == position.z()) {
                return row;
            }
        }
        return null;
    }

    static boolean validPosition(Pos pos) {
        return Math.abs(pos.x()) <= 30_000_000 && Math.abs(pos.z()) <= 30_000_000
                && Math.abs(pos.y()) <= 100_000 && Float.isFinite(pos.yaw()) && Math.abs(pos.pitch()) <= 90;
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private void send(Player player, String key, Object... values) {
        Component[] components = new Component[values.length];
        for (int i = 0; i < values.length; i++) components[i] = Component.text(String.valueOf(values[i]));
        messages.sendSystem(player, "ja", key, components);
    }

    @Override
    public void close() {
        closed = true;
        worker.shutdownNow();
    }
}
