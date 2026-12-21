package dev.astralrecord.server.feature.combat.dummy;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummyMenu.Change;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummyStore.Definition;
import dev.astralrecord.server.feature.world.NpcAttackTargeting;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

/** WorldPlacementApi と接続し、訓練用カカシの配置・管理画面・戦闘からの命中を管理する。 */
public final class TrainingDummies implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(TrainingDummies.class.getName());
    private final AstralApi api;
    private final Worlds worlds;
    private final MessageCatalog messages;
    private final Predicate<Player> admin;
    private final BiConsumer<Player, Runnable> authorize;
    private final TrainingDummyMenu menu;
    private final EventNode<Event> events = EventNode.all("dev-training-dummies");
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("dev-training-dummies").daemon(true).factory());
    private final AtomicBoolean busy = new AtomicBoolean();
    private long placementRevision = -1L;
    private volatile Map<String, Definition> definitions = Map.of();
    private volatile Map<String, DummyTarget> active = Map.of();
    private volatile boolean closed;

    private record SnapshotState(long revision, Map<String, Definition> definitions) {}

    public record Health(double current, double maximum) {}

    public record Hit(float applied, double finalDamage) {
        static final Hit NONE = new Hit(0f, 0d);
    }

    private static final class MissingDummy extends IOException {
        private final String id;

        private MissingDummy(String id) {
            super("カカシ配置が見つかりません: " + id);
            this.id = id;
        }
    }

    public TrainingDummies(AstralApi api, Worlds worlds, JsonObject bootstrap, MessageCatalog messages,
                           Predicate<Player> admin, BiConsumer<Player, Runnable> authorize) throws IOException {
        this.api = api;
        this.worlds = worlds;
        this.messages = messages;
        this.admin = admin;
        this.authorize = authorize;
        this.menu = new TrainingDummyMenu(messages);
        JsonObject snapshot = bootstrap.getAsJsonObject("placementSnapshot");
        SnapshotState initial = readSnapshot(snapshot);
        prepare(initial.definitions());
        reflect(initial.revision(), initial.definitions());
        events.addListener(PlayerPacketEvent.class, this::drop);
        events.addListener(EventListener.builder(InventoryPreClickEvent.class).ignoreCancelled(false)
                .handler(TrainingDummyMenu::click).build());
        MinecraftServer.getGlobalEventHandler().addChild(events);
    }

    /** 配置 API の同じ世代から、カカシ配置を準備し、tick 上の反映コールバックを返す。 */
    public Runnable prepareReload(JsonObject snapshot) throws IOException {
        SnapshotState next = readSnapshot(snapshot);
        prepare(next.definitions());
        return () -> reflect(next.revision(), next.definitions());
    }

    private static SnapshotState readSnapshot(JsonObject snapshot) throws IOException {
        return new SnapshotState(TrainingDummyStore.revision(snapshot), TrainingDummyStore.fromSnapshot(snapshot));
    }

    public Command command() {
        var command = new Command("dummy");
        command.setCondition((sender, input) ->
                sender instanceof Player player && (input != null || authorized(player)));
        command.setDefaultExecutor((sender, context) -> withAdmin(sender, player -> send(player, "dummy_usage")));
        // 空白・制御文字以外の任意 ID が Brigadier の word() で赤字になるため StringArray で受ける。
        var newId = StringArray("id");
        var savedId = StringArray("placedId");
        savedId.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !authorized(player)) return;
            String input = suggestion.getInput();
            int start = input.lastIndexOf(' ') + 1;
            String partial = input.substring(start).replace("\0", "");
            suggestion.setStart(start + 1);
            suggestion.setLength(partial.length());
            String prefix = partial.toLowerCase(Locale.ROOT);
            definitions.keySet().stream().filter(id -> id.startsWith(prefix)).sorted()
                    .map(SuggestionEntry::new).forEach(suggestion::addEntry);
        });
        command.addSyntax((sender, context) -> withAdmin(sender, player -> {
            if (validLength(context, 3, player)) place(player, TrainingDummyStore.normalize(String.join(" ", context.get(newId))));
        }), Literal("place"), newId);
        command.addSyntax((sender, context) -> withAdmin(sender, player -> {
            if (validLength(context, 3, player)) remove(player, TrainingDummyStore.normalize(String.join(" ", context.get(savedId))));
        }), Literal("remove"), savedId);
        command.addSyntax((sender, context) -> withAdmin(sender, player -> {
            if (validLength(context, 3, player)) open(player, TrainingDummyStore.normalize(String.join(" ", context.get(savedId))));
        }), Literal("open"), savedId);
        command.addSyntax((sender, context) -> withAdmin(sender, player -> {
            if (validLength(context, 2, player)) submit(player, () -> readSnapshot(api.worldPlacements()),
                    next -> send(player, "dummy_reloaded", activeCount(next)));
        }), Literal("reload"));
        return command;
    }

    public boolean isDummy(Entity entity) {
        return target(entity) != null;
    }

    public CombatDefense defense(Entity entity) {
        DummyTarget target = target(entity);
        return target == null ? null : target.defense();
    }

    public Health vitals(Entity entity) {
        DummyTarget target = target(entity);
        return target == null ? null : new Health(target.actualHealth(), TrainingDummyStore.MAX_HEALTH);
    }

    /** 攻撃対象の tick から、防御計算済みのダメージを渡す。 */
    public Hit hit(LivingEntity entity, double damage) {
        DummyTarget target = target(entity);
        return target == null ? Hit.NONE : target.hit(damage);
    }

    private DummyTarget target(Entity entity) {
        return entity instanceof DummyTarget target && !target.isRemoved()
                && active.get(target.definition().id()) == target ? target : null;
    }

    private boolean validLength(CommandContext context, int tokens, Player player) {
        if (context.getInput().strip().split("\\s+").length == tokens) return true;
        send(player, "dummy_usage");
        return false;
    }

    private boolean writeAllowed(Player player) {
        if (!api.canWriteWorldPlacements()) {
            send(player, api.placementsReadOnly() ? "P_6430" : "P_6416");
            return false;
        }
        return true;
    }

    private void place(Player player, String id) {
        if (!writeAllowed(player)) return;
        if (!TrainingDummyStore.validId(id)) {
            send(player, "dummy_invalid_id");
            return;
        }
        String worldId = worlds.worldId(player.getInstance());
        if (worldId == null) {
            send(player, "dummy_world");
            return;
        }
        String worldName = worlds.worldName(worldId);
        Pos position = player.getPosition().withPitch(0);
        submit(player, () -> {
            JsonObject current = api.worldPlacements();
            String revision = current.get("revision").getAsString();
            Map<String, Definition> latest = TrainingDummyStore.fromSnapshot(current);
            Definition existing = latest.get(id);
            String placementId = existing != null ? existing.placementId() : UUID.randomUUID().toString();
            var definition = new Definition(placementId, id, worldId, worldName, position, true,
                    existing != null ? existing.defense() : 0d,
                    existing != null ? existing.magicDefense() : 0d,
                    existing != null && existing.shield(),
                    existing != null ? existing.shieldMax() : 10d,
                    existing != null ? existing.recoveryTicks() : 40L);
            JsonObject saved = api.saveDummyPlacement(revision, TrainingDummyStore.toPlacement(definition));
            return readSnapshot(saved);
        }, next -> {
            send(player, "dummy_placed", id);
            if (authorized(player)) open(player, id);
        });
    }

    private void remove(Player player, String id) {
        if (!writeAllowed(player)) return;
        if (!definitions.containsKey(id)) {
            send(player, "dummy_missing", id);
            return;
        }
        submit(player, () -> {
            JsonObject current = api.worldPlacements();
            String revision = current.get("revision").getAsString();
            Map<String, Definition> latest = TrainingDummyStore.fromSnapshot(current);
            Definition existing = latest.get(id);
            if (existing == null) throw new MissingDummy(id);
            JsonObject saved = api.deleteDummyPlacement(revision, existing.placementId());
            return readSnapshot(saved);
        }, next -> send(player, "dummy_removed", id));
    }

    private void open(Player player, String id) {
        Definition definition = definitions.get(id);
        if (definition == null) {
            send(player, "dummy_missing", id);
            return;
        }
        BedrockInventoryBridge.open(player, createMenu(player, definition));
    }

    private ActionMenu createMenu(Player player, Definition definition) {
        return menu.create(player, definition, change -> {
            var current = BedrockInventoryBridge.page(player.getOpenInventory());
            authorize.accept(player, () -> {
                if (BedrockInventoryBridge.page(player.getOpenInventory()) == current
                        && definitions.get(definition.id()) == definition) modify(player, definition.id(), change);
            });
        });
    }

    private void modify(Player player, String id, Change action) {
        if (!(BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu current)
                || !TrainingDummyMenu.hasDummy(current, id)) return;
        if (!authorized(player)) {
            player.closeInventory();
            send(player, "dummy_denied");
            return;
        }
        if (!writeAllowed(player)) return;
        if (!definitions.containsKey(id)) {
            player.closeInventory();
            send(player, "dummy_missing", id);
            return;
        }
        submit(player, () -> {
            JsonObject snapshot = api.worldPlacements();
            String revision = snapshot.get("revision").getAsString();
            Map<String, Definition> latest = TrainingDummyStore.fromSnapshot(snapshot);
            Definition definition = latest.get(id);
            if (definition == null) throw new MissingDummy(id);
            double defense = definition.defense() + (action == Change.DEFENSE_DOWN ? -1 : action == Change.DEFENSE_UP ? 1 : 0);
            double magic = definition.magicDefense() + (action == Change.MAGIC_DOWN ? -1 : action == Change.MAGIC_UP ? 1 : 0);
            boolean shield = action == Change.TOGGLE_SHIELD ? !definition.shield() : definition.shield();
            double maximum = definition.shieldMax() + (action == Change.SHIELD_DOWN ? -10 : action == Change.SHIELD_UP ? 10 : 0);
            var updated = new Definition(definition.placementId(), id, definition.worldId(), definition.world(),
                    definition.position(), definition.enabled(), defense, magic, shield, maximum, definition.recoveryTicks());
            JsonObject saved = api.saveDummyPlacement(revision, TrainingDummyStore.toPlacement(updated));
            return readSnapshot(saved);
        }, next -> {
            if (!authorized(player) || BedrockInventoryBridge.page(player.getOpenInventory()) != current) return;
            Definition updated = next.get(id);
            if (updated == null) {
                player.closeInventory();
                send(player, "dummy_missing", id);
                return;
            }
            var replacement = createMenu(player, updated);
            if (BedrockInventoryBridge.isBedrock(player)) BedrockInventoryBridge.open(player, replacement);
            else current.refreshFrom(replacement);
        });
    }

    private void drop(PlayerPacketEvent event) {
        if (event.isCancelled() || !(event.getPacket() instanceof ClientPlayerActionPacket action)
                || action.status() != ClientPlayerActionPacket.Status.DROP_ITEM
                && action.status() != ClientPlayerActionPacket.Status.DROP_ITEM_STACK) return;
        Player player = event.getPlayer();
        if (player.getOpenInventory() != null || !authorized(player)) return;
        var eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        if (NpcAttackTargeting.find(player, eye, this::isDummy) instanceof DummyTarget target) {
            event.setCancelled(true);
            authorize.accept(player, () -> {
                if (player.getOpenInventory() != null) return;
                var currentEye = player.getPosition().add(0, player.getEyeHeight(), 0);
                if (NpcAttackTargeting.find(player, currentEye, this::isDummy) == target) open(player, target.definition().id());
            });
        }
    }

    @FunctionalInterface
    private interface ChangeRequest {
        SnapshotState request() throws IOException;
    }

    private void submit(Player player, ChangeRequest request, Consumer<Map<String, Definition>> complete) {
        if (closed || !busy.compareAndSet(false, true)) {
            send(player, "dummy_busy");
            return;
        }
        try {
            worker.execute(ApiConnectionStatus.forSender(player, () -> {
                try {
                    if (!authorized(player)) {
                        finish(player, "dummy_denied");
                        return;
                    }
                    SnapshotState next = request.request();
                    prepare(next.definitions());
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        try {
                            if (closed) return;
                            reflect(next.revision(), next.definitions());
                            if (player.isOnline()) complete.accept(definitions);
                        } catch (RuntimeException failure) {
                            LOG.log(System.Logger.Level.WARNING, "カカシの配置をゲーム内に反映できません", failure);
                            send(player, "dummy_apply_failed");
                        } finally {
                            busy.set(false);
                        }
                    });
                } catch (AstralApi.SnapshotConflict conflict) {
                    finish(player, "dummy_conflict");
                } catch (MissingDummy missing) {
                    finish(player, "dummy_missing", missing.id);
                } catch (IOException | RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING, "カカシ配置の処理に失敗しました", failure);
                    finish(player, "dummy_failed");
                }
            }));
        } catch (RejectedExecutionException stopped) {
            // 停止処理に伴う拒否は正常終了のため、稼働中の拒否のみ記録する。
            if (!closed) ServerExceptions.report("TrainingDummies#submit", stopped);
            busy.set(false);
        }
    }

    private void finish(Player player, String key, Object... values) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            busy.set(false);
            if (!closed) send(player, key, values);
        });
    }

    private String resolveWorldId(Definition definition) {
        String worldId = definition.worldId().isEmpty() ? null : worlds.worldIdForName(definition.worldId());
        if (worldId != null) return worldId;
        return definition.world().isEmpty() ? null : worlds.worldIdForName(definition.world());
    }

    private static long activeCount(Map<String, Definition> definitions) {
        return definitions.values().stream().filter(Definition::enabled).count();
    }

    private void prepare(Map<String, Definition> next) {
        for (Definition definition : next.values()) {
            if (!definition.enabled()) continue;
            DummyTarget target = active.get(definition.id());
            if (matches(target, definition)) continue;
            String worldId = resolveWorldId(definition);
            if (worldId != null) worlds.instance(worldId).loadChunk(definition.position()).join();
        }
    }

    private synchronized void reflect(long revision, Map<String, Definition> next) {
        if (closed || revision < placementRevision) return;
        Map<String, DummyTarget> targets = new LinkedHashMap<>();
        var created = new ArrayList<DummyTarget>();
        try {
            for (Definition definition : next.values()) {
                if (!definition.enabled()) continue;
                DummyTarget target = active.get(definition.id());
                if (matches(target, definition)) {
                    targets.put(definition.id(), target);
                    continue;
                }
                String worldId = resolveWorldId(definition);
                if (worldId == null) continue;
                var instance = worlds.instance(worldId);
                if (!instance.isChunkLoaded(definition.position())) {
                    throw new IllegalStateException("カカシの配置先を読み込めません " + definition.id());
                }
                var replacement = new DummyTarget(definition,
                        messages.component("ja", "dummy_name", Component.text(definition.id())));
                created.add(replacement);
                replacement.setInstance(instance, definition.position()).join();
                if (replacement.getInstance() != instance || !replacement.isActive()) {
                    throw new IllegalStateException("カカシを配置できません " + definition.id());
                }
                replacement.mountLabel();
                targets.put(definition.id(), replacement);
            }
        } catch (RuntimeException failure) {
            created.forEach(Entity::remove);
            throw failure;
        }
        active.forEach((id, target) -> {
            if (targets.get(id) != target) target.remove();
        });
        active = Map.copyOf(targets);
        definitions = next;
        placementRevision = revision;
    }

    private static boolean matches(DummyTarget target, Definition definition) {
        return target != null && !target.isRemoved() && target.isActive() && target.definition().equals(definition);
    }

    private boolean authorized(Player player) {
        return !closed && player.isOnline() && admin.test(player);
    }

    private void withAdmin(CommandSender sender, Consumer<Player> action) {
        if (sender instanceof Player player) authorize.accept(player, () -> action.accept(player));
    }

    private void send(Player player, String key, Object... values) {
        Component[] components = new Component[values.length];
        for (int i = 0; i < values.length; i++) components[i] = Component.text(String.valueOf(values[i]));
        messages.sendSystem(player, "ja", key, components);
    }

    @Override
    public synchronized void close() {
        closed = true;
        worker.shutdownNow();
        MinecraftServer.getGlobalEventHandler().removeChild(events);
        active.values().forEach(Entity::remove);
        active = Map.of();
    }
}
