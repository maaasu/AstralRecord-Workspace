package dev.astralrecord.server.feature.combat.dummy;

import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummyMenu.Change;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummyStore.Definition;
import dev.astralrecord.server.feature.world.NpcAttackTargeting;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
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
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;

/** 訓練用カカシの保存、管理画面、戦闘からの命中を管理する。 */
public final class TrainingDummies implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(TrainingDummies.class.getName());
    private final Worlds worlds;
    private final MessageCatalog messages;
    private final Predicate<Player> admin;
    private final BiConsumer<Player, Runnable> authorize;
    private final TrainingDummyStore store;
    private final TrainingDummyMenu menu;
    private final EventNode<Event> events = EventNode.all("dev2-training-dummies");
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("dev2-training-dummies").daemon(true).factory());
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile Map<String, Definition> definitions;
    private volatile Map<String, DummyTarget> active = Map.of();
    private volatile boolean closed;

    public record Health(double current, double maximum) {}

    public record Hit(float applied, double finalDamage) {
        static final Hit NONE = new Hit(0f, 0d);
    }

    public TrainingDummies(Path root, Worlds worlds, MessageCatalog messages, Predicate<Player> admin,
                           BiConsumer<Player, Runnable> authorize) throws IOException {
        this.worlds = worlds;
        this.messages = messages;
        this.admin = admin;
        this.authorize = authorize;
        this.store = new TrainingDummyStore(root.resolve("data/training-dummies.yml"));
        this.menu = new TrainingDummyMenu(messages);
        definitions = store.load();
        prepare(definitions);
        reflect(definitions);
        events.addListener(PlayerPacketEvent.class, this::drop);
        events.addListener(EventListener.builder(InventoryPreClickEvent.class).ignoreCancelled(false)
                .handler(TrainingDummyMenu::click).build());
        MinecraftServer.getGlobalEventHandler().addChild(events);
    }

    public Command command() {
        var command = new Command("dummy");
        command.setCondition((sender, input) ->
                sender instanceof Player player && (input != null || authorized(player)));
        command.setDefaultExecutor((sender, context) -> withAdmin(sender, player -> send(player, "dummy_usage")));
        var newId = Word("id");
        var savedId = Word("placedId");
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
            if (validLength(context, 3, player)) place(player, TrainingDummyStore.normalize(context.get(newId)));
        }), Literal("place"), newId);
        command.addSyntax((sender, context) -> withAdmin(sender, player -> {
            if (validLength(context, 3, player)) remove(player, TrainingDummyStore.normalize(context.get(savedId)));
        }), Literal("remove"), savedId);
        command.addSyntax((sender, context) -> withAdmin(sender, player -> {
            if (validLength(context, 3, player)) open(player, TrainingDummyStore.normalize(context.get(savedId)));
        }), Literal("open"), savedId);
        command.addSyntax((sender, context) -> withAdmin(sender, player -> {
            if (validLength(context, 2, player)) submit(player, false, store::load,
                    next -> send(player, "dummy_reloaded", next.size()));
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

    private void place(Player player, String id) {
        if (!TrainingDummyStore.validId(id)) {
            send(player, "dummy_invalid_id");
            return;
        }
        String worldId = worlds.worldId(player.getInstance());
        if (worldId == null) {
            send(player, "dummy_world");
            return;
        }
        var definition = new Definition(id, worlds.worldName(worldId), player.getPosition().withPitch(0),
                0d, 0d, false, 10d, 40L);
        submit(player, true, () -> changing(id, definition), next -> {
            send(player, "dummy_placed", id);
            if (authorized(player)) open(player, id);
        });
    }

    private void remove(Player player, String id) {
        if (!definitions.containsKey(id)) {
            send(player, "dummy_missing", id);
            return;
        }
        submit(player, true, () -> changing(id, null), next -> send(player, "dummy_removed", id));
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
        Definition definition = definitions.get(id);
        if (definition == null) {
            player.closeInventory();
            send(player, "dummy_missing", id);
            return;
        }
        double defense = definition.defense() + (action == Change.DEFENSE_DOWN ? -1 : action == Change.DEFENSE_UP ? 1 : 0);
        double magic = definition.magicDefense() + (action == Change.MAGIC_DOWN ? -1 : action == Change.MAGIC_UP ? 1 : 0);
        boolean shield = action == Change.TOGGLE_SHIELD ? !definition.shield() : definition.shield();
        double maximum = definition.shieldMax() + (action == Change.SHIELD_DOWN ? -10 : action == Change.SHIELD_UP ? 10 : 0);
        var updated = new Definition(id, definition.world(), definition.position(), defense, magic, shield,
                maximum, definition.recoveryTicks());
        submit(player, true, () -> changing(id, updated), next -> {
            if (!authorized(player) || BedrockInventoryBridge.page(player.getOpenInventory()) != current) return;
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

    private Map<String, Definition> changing(String id, Definition definition) {
        Map<String, Definition> next = new LinkedHashMap<>(definitions);
        if (definition == null) next.remove(id);
        else next.put(id, definition);
        return Collections.unmodifiableMap(next);
    }

    @FunctionalInterface
    private interface ChangeRequest {
        Map<String, Definition> request() throws IOException;
    }

    private void submit(Player player, boolean persist, ChangeRequest request, Consumer<Map<String, Definition>> complete) {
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
                    Map<String, Definition> next = request.request();
                    prepare(next);
                    if (persist) {
                        if (!authorized(player)) {
                            finish(player, "dummy_denied");
                            return;
                        }
                        store.save(next.values());
                        definitions = next;
                    }
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        try {
                            if (closed) return;
                            reflect(next);
                            definitions = next;
                            if (player.isOnline()) complete.accept(next);
                        } catch (RuntimeException failure) {
                            LOG.log(System.Logger.Level.WARNING, "カカシの配置をゲーム内に反映できません", failure);
                            send(player, "dummy_apply_failed");
                        } finally {
                            busy.set(false);
                        }
                    });
                } catch (IOException | RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING, "カカシ配置の処理に失敗しました", failure);
                    finish(player, "dummy_failed");
                }
            }));
        } catch (RejectedExecutionException stopped) {
            busy.set(false);
        }
    }

    private void finish(Player player, String key) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            busy.set(false);
            if (!closed) send(player, key);
        });
    }

    private void prepare(Map<String, Definition> next) {
        for (Definition definition : next.values()) {
            DummyTarget target = active.get(definition.id());
            if (matches(target, definition)) continue;
            String worldId = worlds.worldIdForName(definition.world());
            if (worldId != null) worlds.instance(worldId).loadChunk(definition.position()).join();
        }
    }

    private synchronized void reflect(Map<String, Definition> next) {
        if (closed) return;
        Map<String, DummyTarget> targets = new LinkedHashMap<>();
        var created = new ArrayList<DummyTarget>();
        try {
            for (Definition definition : next.values()) {
                DummyTarget target = active.get(definition.id());
                if (matches(target, definition)) {
                    targets.put(definition.id(), target);
                    continue;
                }
                String worldId = worlds.worldIdForName(definition.world());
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
