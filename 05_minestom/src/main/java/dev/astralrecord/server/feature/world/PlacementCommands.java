package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.world.teleporter.WaystoneDefinition;
import dev.astralrecord.server.feature.world.teleporter.WaystoneEntities;
import dev.astralrecord.server.feature.world.teleporter.WaystoneMenu;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.text.ChatActions;
import java.io.IOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.Material;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.world.teleporter.WaystoneViewCache;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.text.MessageCatalog;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** 管理者による配置再読込と、プレイヤーが使用するウェイストーンを接続する。 */
public final class PlacementCommands implements AutoCloseable {
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final String TELEPORTER_USAGE =
            "/teleporter <set <名前> <true|false> <解除ゴールド> [アイコン]|remove <ID>|list|reload>";
    private static final String RELOAD_USAGE = "/worldplacements reload";

    private final Worlds worlds;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final AdminCommandAccess admins;
    private final InventoryActions inventories;
    private final RuntimeLoader runtimeLoader;
    private final WaystoneEntities entities = new WaystoneEntities();
    private final WaystoneViewCache<Player, ViewKey> viewAccess = new WaystoneViewCache<>(System::nanoTime);
    private final Semaphore waystoneViewReads = new Semaphore(8);
    private Task waystoneViews;
    private final Set<Player> interacting = new HashSet<>();
    private final EventNode<Event> events = EventNode.all("world-placements");
    private final Set<Session> pendingPayments = new HashSet<>();
    private boolean updating;
    private int payments;
    private final ExecutorService placementRequests =
            Executors.newSingleThreadExecutor(Thread.ofVirtual().name("astral-placement").factory());
    private volatile PlacementState state;
    private volatile boolean closed;

    @FunctionalInterface
    public interface RuntimeLoader {
        Runnable prepare(JsonObject placements) throws IOException;
    }

    @FunctionalInterface
    private interface PlacementRequest {
        JsonObject execute() throws IOException;
    }

    private record PlacementState(String revision, Map<String, WaystoneDefinition> waystones) {
        public static PlacementState read(JsonObject snapshot) throws IOException {
            return new PlacementState(snapshot.get("revision").getAsString(), WaystoneDefinition.fromSnapshot(snapshot));
        }
    }

    private record ViewKey(Session session, UUID account, long generation) {}

    private record WaystoneVisit(Player player, Session session, UUID account, long generation, WaystoneDefinition source) {}

    private PlacementCommands(Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess admins, InventoryActions inventories,
                              RuntimeLoader runtimeLoader) {
        this.worlds = worlds;
        this.api = api;
        this.sessions = sessions;
        this.admins = admins;
        this.inventories = inventories;
        this.runtimeLoader = runtimeLoader;
    }

    public static PlacementCommands register(Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess admins,
                                      InventoryActions inventories, JsonObject bootstrap,
                                      RuntimeLoader runtimeLoader) throws IOException {
        var commands = new PlacementCommands(worlds, api, sessions, admins, inventories, runtimeLoader);
        commands.state = PlacementState.read(bootstrap.getAsJsonObject("placementSnapshot"));
        var definitions = commands.state.waystones().values();
        WaystoneEntities.loadChunks(definitions, commands::instance);
        commands.entities.replace(definitions, commands::instance, () -> {});
        commands.registerCommands();
        commands.registerInteractions();
        commands.waystoneViews = MinecraftServer.getSchedulerManager().buildTask(commands::syncWaystoneViews)
                .repeat(TaskSchedule.tick(10)).schedule();
        return commands;
    }

    private void registerCommands() {
        var manager = MinecraftServer.getCommandManager();
        var placements = new Command("worldplacements");
        placements.setCondition(admins.condition(true));
        placements.setDefaultExecutor((sender, context) -> worldAdmin(sender,
                session -> usage(sender, session, RELOAD_USAGE)));
        placements.addSyntax((sender, context) -> worldAdmin(sender, session -> {
            if (GameCommands.hasTokenCount(context, 2)) reload(sender, session);
            else usage(sender, session, RELOAD_USAGE);
        }), Literal("reload"));
        manager.register(placements);

        var teleporter = new Command("teleporter");
        teleporter.setCondition(admins.conditionBuilder(false));
        teleporter.setDefaultExecutor((sender, context) -> teleporterAdmin(sender,
                (player, session) -> usage(player, session, TELEPORTER_USAGE)));
        var name = Word("waystoneName");
        var lock = Word("lockEnabled");
        lock.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !admins.maySuggestBuilder(player)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            for (String value : new String[] {"true", "false"}) {
                if (value.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(value));
            }
        });
        var cost = ArgumentType.Long("unlockGold");
        var icon = Word("icon");
        icon.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !admins.maySuggestBuilder(player)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            if (prefix.isBlank()) return;
            Material.values().stream().filter(material -> material != Material.AIR)
                    .map(material -> material.key().value())
                    .filter(value -> value.startsWith(prefix)).sorted().limit(40)
                    .forEach(value -> suggestion.addEntry(new SuggestionEntry(value)));
        });
        teleporter.addSyntax((sender, context) -> teleporterAdmin(sender, (player, session) -> {
            if (GameCommands.hasTokenCount(context, 5))
                create(player, session, context.get(name), context.get(lock), context.get(cost), null);
            else usage(player, session, TELEPORTER_USAGE);
        }), Literal("set"), name, lock, cost);
        teleporter.addSyntax((sender, context) -> teleporterAdmin(sender, (player, session) -> {
            if (GameCommands.hasTokenCount(context, 6))
                create(player, session, context.get(name), context.get(lock), context.get(cost),
                        context.get(icon));
            else usage(player, session, TELEPORTER_USAGE);
        }), Literal("set"), name, lock, cost, icon);
        var id = Word("waystoneId");
        id.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !admins.maySuggestBuilder(player)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            state.waystones().values().stream().filter(stone -> stone.lookupId().startsWith(prefix))
                    .map(WaystoneDefinition::id).sorted().limit(40)
                    .forEach(value -> suggestion.addEntry(new SuggestionEntry(value)));
        });
        teleporter.addSyntax((sender, context) -> teleporterAdmin(sender, (player, session) -> {
            if (GameCommands.hasTokenCount(context, 3)) remove(player, session, context.get(id));
            else usage(player, session, TELEPORTER_USAGE);
        }), Literal("remove"), id);
        teleporter.addSyntax((sender, context) -> teleporterAdmin(sender, (player, session) -> {
            if (GameCommands.hasTokenCount(context, 2)) list(player, session);
            else usage(player, session, TELEPORTER_USAGE);
        }), Literal("list"));
        teleporter.addSyntax((sender, context) -> teleporterAdmin(sender, (player, session) -> {
            if (GameCommands.hasTokenCount(context, 2)) reload(player, session);
            else usage(player, session, TELEPORTER_USAGE);
        }), Literal("reload"));
        manager.register(teleporter);
    }

    private void worldAdmin(CommandSender sender, Consumer<Session> action) {
        if (closed) return;
        if (sender instanceof Player player) admins.run(player, action);
        else if (sender == MinecraftServer.getCommandManager().getConsoleSender()) action.accept(null);
    }

    private void teleporterAdmin(CommandSender sender, BiConsumer<Player, Session> action) {
        if (closed) return;
        if (sender instanceof Player player) admins.runBuilder(player, session -> action.accept(player, session));
        else send(sender, null, "player_only");
    }

    private void usage(CommandSender sender, Session session, String usage) {
        sender.sendMessage(api.messages().systemColored(language(session), "command_usage", "usage", usage));
    }

    private void reload(CommandSender sender, Session session) {
        request(sender, session, null, api::worldPlacements, data -> send(sender, session, "P_6412",
                data.getAsJsonArray("spawners").size(), data.getAsJsonArray("npcs").size(),
                state.waystones().values().stream().filter(WaystoneDefinition::enabled).count()));
    }

    private void create(Player player, Session session, String name, String lock, long cost, String iconName) {
        if (!api.canWriteWorldPlacements()) {
            send(player, session, api.placementsReadOnly() ? "P_6430" : "P_6416");
            return;
        }
        boolean locked = "true".equalsIgnoreCase(lock);
        Material icon = WaystoneDefinition.material(iconName);
        if (name.isBlank() || name.length() > 128 || !locked && !"false".equalsIgnoreCase(lock) || cost < 0
                || locked && cost > WaystoneDefinition.MAX_EDITOR_UNLOCK_GOLD
                || iconName != null && icon == null) {
            send(player, session, "P_5951");
            return;
        }
        String world = worlds.id(player.getInstance());
        if (world == null || !worlds.isFixedPlacementWorld(world)) {
            send(player, session, "P_6417");
            return;
        }
        var definition = WaystoneDefinition.capture(name, world, worlds.paperWorldName(world),
                player.getPosition(), locked, cost, icon);
        JsonObject placement = definition.placement(player.getUuid());
        request(player, session, definition.id(), () -> {
                    var current = api.worldPlacements();
                    return api.saveWaystonePlacement(current.get("revision").getAsString(), placement);
                },
                data -> send(player, session, "P_5959",
                        ChatActions.copyable(definition.id(), api.messages(), language(session)),
                        colored(definition.name())));
    }

    private void remove(Player player, Session session, String id) {
        if (!api.canWriteWorldPlacements()) {
            send(player, session, api.placementsReadOnly() ? "P_6430" : "P_6416");
            return;
        }
        var before = state;
        var definition = before.waystones().get(id.toLowerCase(Locale.ROOT));
        if (definition == null) {
            send(player, session, "P_5960", id);
            return;
        }
        request(player, session, definition.id(), () -> {
                    var current = PlacementState.read(api.worldPlacements());
                    if (!definition.equals(current.waystones().get(definition.lookupId()))) {
                        throw new AstralApi.SnapshotConflict("削除対象の配置が変更されています");
                    }
                    return api.deleteWaystonePlacement(current.revision(), definition.placementId());
                },
                data -> send(player, session, "waystone_removed", definition.id()));
    }

    private void list(Player player, Session session) {
        var waystones = state.waystones().values().stream().filter(WaystoneDefinition::enabled)
                .sorted(Comparator.comparing(WaystoneDefinition::id)).toList();
        send(player, session, "P_5958", waystones.size());
        for (var stone : waystones)
            send(player, session, "P_5961",
                    ChatActions.copyable(stone.id(), api.messages(), language(session)),
                    colored(stone.name()), stone.worldName(), stone.lockEnabled(),
                    stone.unlockGold(), stone.displayIcon().key().value());
    }

    /** 権限確認済みの配置操作は一つの更新キューと読込時の revision を使う。 */
    public void save(Player player, JsonObject row, Runnable completed) {
        change(player, () -> api.saveWorldPlacement(state.revision(), row), completed);
    }

    public void remove(Player player, String id, Runnable completed) {
        change(player, () -> api.deleteWorldPlacement(state.revision(), id), completed);
    }

    private void change(Player player, PlacementRequest action, Runnable completed) {
        var session = sessions.get(player);
        if (session == null || !player.isOnline()) return;
        if (!api.canWriteWorldPlacements()) {
            send(player, session, api.placementsReadOnly() ? "P_6430" : "P_6416");
            return;
        }
        request(player, session, null, action, ignored -> {
            if (player.isOnline() && sessions.get(player) == session) completed.run();
        });
    }

    public void reload(Player player, Runnable completed) {
        var session = sessions.get(player);
        if (session != null) request(player, session, null, api::worldPlacements, ignored -> {
            if (player.isOnline() && sessions.get(player) == session) completed.run();
        });
    }

    public JsonObject createRow(String kind, String id, String worldName, double x, double y, double z, float yaw, float pitch)
            throws IOException {
        String worldId = worlds.resolve(worldName);
        if (worldId == null || worlds.isTemporaryWorld(worldName))
            throw new IOException("固定ワールドの配置だけを保存できます。");
        var row = new JsonObject();
        row.addProperty("placementId", id == null ? UUID.randomUUID().toString() : id);
        row.addProperty("kind", kind);
        row.addProperty("worldId", worldId);
        row.addProperty("worldName", worlds.paperWorldName(worldId));
        row.addProperty("x", x);
        row.addProperty("y", y);
        row.addProperty("z", z);
        row.addProperty("yaw", yaw);
        row.addProperty("pitch", pitch);
        row.addProperty("enabled", true);
        return row;
    }

    private void request(CommandSender sender, Session session, String affectedId, PlacementRequest work,
                         Consumer<JsonObject> completed) {
        if (closed) return;
        if (!startPlacementUpdate()) {
            send(sender, session, "request_pending");
            return;
        }
        send(sender, session, affectedId == null ? "P_6411" : "waystone_save_start");
        try {
            placementRequests.execute(ApiConnectionStatus.forSender(sender, () -> {
                String failureKey = affectedId == null ? "P_6413" : "P_6419";
                try {
                    JsonObject snapshot = work.execute();
                    if (affectedId != null) failureKey = "P_6420";
                    var next = PlacementState.read(snapshot);
                    if (Long.parseLong(next.revision()) < Long.parseLong(state.revision()))
                        throw new IOException("配置の revision が現在より古いです");
                    var runtime = api.npcState(snapshot, worlds.names());
                    var applyRuntime = runtimeLoader.prepare(runtime);
                    WaystoneEntities.loadChunks(next.waystones().values(), this::instance);
                    String applyFailureKey = failureKey;
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        try {
                            if (closed) return;
                            entities.replace(next.waystones().values(), this::instance, applyRuntime);
                            state = next;
                            completed.accept(runtime);
                        } catch (RuntimeException failure) {
                            reportFailure(sender, session, affectedId, applyFailureKey, failure);
                        } finally {
                            finishPlacementUpdate();
                        }
                    });
                } catch (Exception failure) {
                    String key = failure instanceof AstralApi.SnapshotConflict ? "P_6418" : failureKey;
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        finishPlacementUpdate();
                        if (!closed) reportFailure(sender, session, affectedId, key, failure);
                    });
                }
            }));
        } catch (RejectedExecutionException stopped) {
            // サーバー停止中の実行拒否は無視する。
            finishPlacementUpdate();
        }
    }

    private synchronized boolean startPlacementUpdate() {
        pendingPayments.removeIf(session -> !session.inventory.waystoneUnlockPending());
        if (closed || updating || payments > 0 || !pendingPayments.isEmpty()) return false;
        updating = true;
        return true;
    }

    private synchronized void finishPlacementUpdate() {
        updating = false;
    }

    private synchronized boolean startPayment() {
        if (closed || updating) return false;
        payments++;
        return true;
    }

    private synchronized void finishPayment(Session session) {
        if (session.inventory.waystoneUnlockPending()) pendingPayments.add(session);
        payments--;
    }

    private void reportFailure(CommandSender sender, Session session, String id, String key, Exception failure) {
        System.getLogger(PlacementCommands.class.getName()).log(System.Logger.Level.WARNING,
                "配置を更新できませんでした", failure);
        Object idArg = id == null ? ""
                : sender instanceof Player ? ChatActions.copyable(id, api.messages(), language(session)) : id;
        send(sender, session, key, idArg);
    }

    private String worldId(WaystoneDefinition stone) {
        String id = worlds.resolve(stone.worldId());
        if (id == null) id = worlds.resolve(stone.worldName());
        return id;
    }

    private Instance instance(WaystoneDefinition stone) {
        String id = worldId(stone);
        return id == null || !worlds.contains(id) ? null : worlds.instance(id);
    }

    private void registerInteractions() {
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() == PlayerHand.MAIN) interact(event.getPlayer(), event.getTarget(), true);
        });
        events.addListener(EntityAttackEvent.class, event -> {
            if (event.getEntity() instanceof Player player) attack(player, event.getTarget());
        });
        MinecraftServer.getGlobalEventHandler().addChild(events);
    }

    private void syncWaystoneViews() {
        if (closed) return;
        viewAccess.prune((player, key) -> key.equals(viewKey(player)));
        entities.syncViews(this::confirmedWaystone, (player, definition) -> {
            var session = sessions.get(player);
            return session != null && session.guiPackReady ? confirmedWaystone(player, definition) : null;
        });
    }

    private Boolean confirmedWaystone(Player player, WaystoneDefinition definition) {
        ViewKey key = viewKey(player);
        if (key == null) return null;
        if (!definition.lockEnabled()) return true;
        Set<String> confirmed = viewAccess.resolve(player, key, (viewer, read) -> beginWaystoneView(viewer, key, read));
        return confirmed == null ? null : definition.isUnlocked(confirmed);
    }

    private ViewKey viewKey(Player player) {
        var session = sessions.get(player);
        if (closed || !player.isOnline() || session == null || session.joining || session.transferring || session.reloading)
            return null;
        var character = session.character;
        if (character == null || !character.gameplay()) return null;
        return new ViewKey(session, character.accountId(), session.characterGeneration);
    }

    private boolean beginWaystoneView(Player player, ViewKey key, WaystoneViewCache.Read<ViewKey> read) {
        if (!waystoneViewReads.tryAcquire()) return false;
        boolean admitted = false;
        try {
            admitted = sessions.submit(key.session(), () -> loadWaystoneView(player, key, read));
            return admitted;
        } finally {
            if (!admitted) waystoneViewReads.release();
        }
    }

    private void loadWaystoneView(Player player, ViewKey key, WaystoneViewCache.Read<ViewKey> read) {
        Set<String> ids = null;
        try {
            if (key.equals(viewKey(player))) ids = api.unlockedWaystones(key.account());
        } catch (IOException unavailable) {
            // 表示用なので操作を失敗させず、既定表示のまま再取得を待つ。
            ServerExceptions.report("PlacementCommands#loadWaystoneView", unavailable);
        } finally {
            waystoneViewReads.release();
            Set<String> confirmed = ids;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!closed) viewAccess.complete(player, read, key.equals(viewKey(player)) ? confirmed : null);
            });
        }
    }

    public boolean handles(Entity entity) {
        return entities.forEntity(entity) != null;
    }

    /** ネイティブの Entity 攻撃と、統合版の視線で補完した左クリックを受ける。 */
    public void attack(Player player, Entity target) {
        interact(player, target, false);
    }

    private void interact(Player player, Entity target, boolean rightClick) {
        var source = entities.forEntity(target);
        if (source == null) return;
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            Session session = sessions.get(player);
            if (session == null || session.character == null) return;
            var visit = new WaystoneVisit(player, session, session.character.accountId(), session.characterGeneration, source);
            if (!canVisit(visit) || !entities.reaches(player, source, true) || !interacting.add(player)) return;
            if (!sessions.submit(session, () -> readUnlocks(visit, rightClick))) {
                interacting.remove(player);
                send(player, session, "request_pending");
            }
        });
    }

    private void readUnlocks(WaystoneVisit visit, boolean rightClick) {
        try {
            if (!currentCharacter(visit)) {
                interactionResult(visit, () -> {});
                return;
            }
            Set<String> unlocked = api.unlockedWaystones(visit.account());
            interactionResult(visit, () -> {
                if (visit.source().isUnlocked(unlocked)) {
                    open(visit, unlocked, 0);
                } else if (rightClick) {
                    unlock(visit);
                } else {
                    send(visit.player(), visit.session(), "P_5956", colored(visit.source().name()), visit.source().unlockGold());
                }
            });
        } catch (IOException unavailable) {
            ServerExceptions.report("PlacementCommands#readUnlocks", unavailable);
            interactionResult(visit, () -> send(visit.player(), visit.session(), "P_5964"));
        }
    }

    private void unlock(WaystoneVisit visit) {
        var session = visit.session();
        UUID lease;
        synchronized (session) {
            lease = session.leaseId;
            if (lease == null || !visit.account().equals(session.leaseAccount)
                    || session.inventoryDefinitions == null || session.uncertainInventory
                    || !inventories.canWriteInventory(visit.player(), session, visit.account())) {
                send(visit.player(), session, "P_5963");
                return;
            }
            if (session.pendingPetGrant != null || !session.inventory.reserveWaystoneUnlock()) {
                send(visit.player(), session, "request_pending");
                return;
            }
        }
        interacting.add(visit.player());
        if (!sessions.submit(session, () -> payAndUnlock(visit, lease))) {
            session.inventory.releaseWaystoneUnlock();
            interacting.remove(visit.player());
            send(visit.player(), session, "request_pending");
        }
    }

    private void payAndUnlock(WaystoneVisit visit, UUID lease) {
        var session = visit.session();
        ViewKey displayKey = viewKey(visit.player());
        long cost = visit.source().unlockGold();
        boolean permitted = startPayment();
        try {
            if (!permitted) {
                interactionResult(visit, () -> send(visit.player(), session, "request_pending"));
                return;
            }
            if (!currentCharacter(visit) || !lease.equals(session.leaseId) || !sourceCurrent(visit)) {
                interactionResult(visit, () -> {});
                return;
            }
            var definitions = session.inventoryDefinitions;
            inventories.flushLocal(session);
            Set<String> unlocked = api.unlockedWaystones(visit.account());
            if (!currentCharacter(visit) || !lease.equals(session.leaseId) || !sourceCurrent(visit)) {
                interactionResult(visit, () -> {});
                return;
            }
            if (visit.source().isUnlocked(unlocked)) {
                interactionResult(visit, () -> open(visit, unlocked, 0));
                return;
            }
            var view = session.inventory.view();
            if (GoldCurrency.balance(view) < cost) {
                interactionResult(visit, () -> send(visit.player(), session, "P_5955", cost));
                return;
            }
            if (visit.source().id().length() > 100) throw new IOException("解放 ID が保存可能な長さを超えています");
            var paid = cost == 0 ? view : GoldCurrency.change(view, -cost, UUID.randomUUID());
            try {
                session.inventory.saveWaystoneUnlock(inventories.store, lease, definitions, view, paid, visit.source().id());
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (displayKey != null && Objects.equals(displayKey, viewKey(visit.player())))
                        viewAccess.invalidate(visit.player());
                });
            } finally {
                if (session.inventory.view() != view) inventories.refreshPersistedInventory(visit.player(), session);
            }
            interactionResult(visit, () -> {
                send(visit.player(), session, "P_5952", colored(visit.source().name()), cost);
                playUnlockSound(visit);
            });
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("PlacementCommands#payAndUnlock", failure);
            String message = session.inventory.waystoneUnlockPending() ? "waystone_unlock_pending" : "P_5963";
            interactionResult(visit, () -> send(visit.player(), session, message));
        } finally {
            if (permitted) finishPayment(session);
            session.inventory.releaseWaystoneUnlock();
        }
    }

    private void interactionResult(WaystoneVisit visit, Runnable result) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            interacting.remove(visit.player());
            if (canVisit(visit)) result.run();
        });
    }

    private boolean currentCharacter(WaystoneVisit visit) {
        var session = visit.session();
        var character = session.character;
        return !closed && visit.player().isOnline() && sessions.isCurrent(visit.player(), session)
                && !session.joining && !session.transferring && !session.reloading && character != null
                && character.gameplay() && visit.account().equals(character.accountId())
                && session.characterGeneration == visit.generation();
    }

    private boolean sourceCurrent(WaystoneVisit visit) {
        return visit.source().equals(state.waystones().get(visit.source().lookupId()));
    }

    private boolean canVisit(WaystoneVisit visit) {
        return currentCharacter(visit) && sourceCurrent(visit) && entities.reaches(visit.player(), visit.source(), false);
    }

    private void open(WaystoneVisit visit, Set<String> unlocked, int page) {
        if (!canVisit(visit)) return;
        String world = worldId(visit.source());
        var destinations = state.waystones().values().stream().filter(WaystoneDefinition::enabled)
                .filter(stone -> !stone.equals(visit.source()) && world.equals(worldId(stone))).toList();
        WaystoneMenu.open(visit.player(), api.messages(), language(visit.session()), destinations, unlocked, page,
                next -> open(visit, unlocked, next), target -> travel(visit, unlocked, target));
    }

    private void travel(WaystoneVisit visit, Set<String> unlocked, WaystoneDefinition target) {
        var player = visit.player();
        if (!canVisit(visit) || !target.equals(state.waystones().get(target.lookupId())) || !target.enabled()) {
            send(player, visit.session(), "P_5954");
            return;
        }
        if (!target.isUnlocked(unlocked)) {
            send(player, visit.session(), "P_5962");
            return;
        }
        String world = worldId(visit.source());
        if (world == null || !world.equals(worldId(target))) {
            send(player, visit.session(), "P_5954");
            return;
        }
        player.closeInventory();
        worlds.moveWithinWorldGuarded(player, world, target.position().withView(player.getPosition()),
                () -> canVisit(visit) && target.enabled() && target.equals(state.waystones().get(target.lookupId())))
                .whenComplete((unused, failure) -> {
                    if (failure != null) {
                        Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                        if (!(cause instanceof CancellationException)) {
                            ServerExceptions.report("PlacementCommands#travel", cause);
                        }
                    }
                    sessions.onTick(player, visit.session(), () -> {
                        if (!currentCharacter(visit)) return;
                        if (failure == null) send(player, visit.session(), "P_5953", colored(target.name()));
                        else send(player, visit.session(), "P_5954");
                    });
                });
    }

    private static void playUnlockSound(WaystoneVisit visit) {
        var player = visit.player();
        var point = visit.source().center();
        player.playSound(Sound.sound(Key.key("minecraft:block.beacon.activate"), Sound.Source.PLAYER, 0.65f, 1.18f),
                point.x(), point.y(), point.z());
        player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_block.chime"), Sound.Source.PLAYER, 0.55f, 1.7f),
                point.x(), point.y(), point.z());
    }

    private static String language(Session session) {
        return session == null ? "ja" : session.language;
    }

    private void send(CommandSender sender, Session session, String key, Object... arguments) {
        if (sender instanceof Player player && (!player.isOnline()
                || session != null && !sessions.isCurrent(player, session))) return;
        sender.sendMessage(formatSystemMessage(api.messages(), language(session), key, arguments));
    }

    static Component formatSystemMessage(MessageCatalog messages, String language, String key, Object... arguments) {
        var values = Arrays.stream(arguments)
                .map(value -> value instanceof Component component ? component : Component.text(String.valueOf(value)))
                .toArray(Component[]::new);
        return messages.system(language, key, values);
    }

    static Component colored(String text) {
        return text == null ? Component.empty() : COLORS.deserialize(text.replace('§', '&'));
    }

    @Override
    public void close() {
        closed = true;
        if (waystoneViews != null) waystoneViews.cancel();
        viewAccess.clear();
        placementRequests.shutdownNow();
        MinecraftServer.getGlobalEventHandler().removeChild(events);
        entities.close();
    }
}
