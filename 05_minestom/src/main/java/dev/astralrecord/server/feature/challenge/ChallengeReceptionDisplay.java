package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerChunkLoadEvent;
import net.minestom.server.event.player.PlayerChunkUnloadEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** 挑戦開始地点の案内と、接続に合った受付モデルを受信済みチャンクに表示する。 */
public final class ChallengeReceptionDisplay implements AutoCloseable {
    private static final long RECEPTION_TAG = 0x4153545245435054L;
    // 旧Paper・Geyserの受付表示契約。挑戦そのものの距離条件とは別。
    private enum Style {
        BOSS(0, 64 * 64, 2.85, "astralrecord:boss_reception_altar", Material.IRON_SWORD),
        DUNGEON(1, 48 * 48, 3.2, "astralrecord:dungeon_reception_gate", Material.OBSIDIAN);

        public final int wireId;
        public final int rangeSquared;
        public final double promptHeight;
        public final String itemModel;
        public final Material fallback;

        Style(int wireId, int rangeSquared, double promptHeight, String itemModel, Material fallback) {
            this.wireId = wireId;
            this.rangeSquared = rangeSquared;
            this.promptHeight = promptHeight;
            this.itemModel = itemModel;
            this.fallback = fallback;
        }
    }

    private record Key(ChallengeType type, String id) {}

    private final EventNode<Event> events = EventNode.all("challenge-reception");
    private final Predicate<Player> javaPackReady;
    private final BiFunction<Player, Definition, Component> promptText;
    private final Map<Player, Chunks> sent = new HashMap<>();
    private final Map<Key, Reception> receptions = new HashMap<>();
    private Task task;
    private boolean closed;

    private record Chunks(Instance world, Set<Long> values) {}
    private record Position(Instance world, Pos origin) {}

    public ChallengeReceptionDisplay(Predicate<Player> javaPackReady, BiFunction<Player, Definition, Component> promptText) {
        this.javaPackReady = javaPackReady;
        this.promptText = promptText;
    }

    public synchronized void start(Supplier<Collection<Definition>> definitions, Function<String, Instance> world) {
        if (closed || task != null) return;
        events.addListener(PlayerChunkLoadEvent.class,
                event -> chunkSent(event.getPlayer(), event.getChunkX(), event.getChunkZ()));
        events.addListener(PlayerChunkUnloadEvent.class,
                event -> chunkDiscarded(event.getPlayer(), event.getChunkX(), event.getChunkZ()));
        events.addListener(PlayerSpawnEvent.class, event -> spawned(event.getPlayer()));
        events.addListener(PlayerRespawnEvent.class, event -> forgetViewer(event.getPlayer(), true));
        events.addListener(PlayerDisconnectEvent.class, event -> disconnected(event.getPlayer()));
        MinecraftServer.getGlobalEventHandler().addChild(events);
        task = MinecraftServer.getSchedulerManager().buildTask(() -> sync(definitions.get(), world))
                .repeat(TaskSchedule.tick(10)).schedule();
    }

    public synchronized void chunkSent(Player player, int x, int z) {
        if (closed || player.getInstance() == null) return;
        Chunks chunks = sent.compute(player, (ignored, old) -> old != null && old.world() == player.getInstance()
                ? old : new Chunks(player.getInstance(), new HashSet<>()));
        chunks.values().add(CoordConversion.chunkIndex(x, z));
    }

    public synchronized void chunkDiscarded(Player player, int x, int z) {
        Chunks chunks = sent.get(player);
        if (chunks == null || chunks.world() != player.getInstance()) return;
        if (!chunks.values().remove(CoordConversion.chunkIndex(x, z))) return;
        for (var reception : receptions.values()) {
            var at = reception.position;
            if (at.world() == chunks.world() && at.origin().chunkX() == x && at.origin().chunkZ() == z)
                reception.hide(player, true);
        }
    }

    private synchronized void spawned(Player player) {
        Chunks chunks = sent.get(player);
        if (chunks != null && chunks.world() != player.getInstance()) sent.remove(player);
        // 同じ座標へ戻った場合も、前のワールドで送った表示を再利用しない。
        forgetViewer(player, true);
    }

    private synchronized void disconnected(Player player) {
        sent.remove(player);
        forgetViewer(player, false);
    }

    private synchronized void forgetViewer(Player player, boolean sendDestroy) {
        for (var reception : receptions.values()) {
            reception.hide(player, sendDestroy);
        }
    }

    public synchronized void sync(Collection<Definition> definitions, Function<String, Instance> resolve) {
        if (closed) return;
        sent.entrySet().removeIf(entry -> entry.getKey().isRemoved()
                || entry.getKey().getInstance() != entry.getValue().world());
        Map<Instance, List<Player>> byWorld = new HashMap<>();
        sent.keySet().forEach(player -> {
            if (!player.isDead()) byWorld.computeIfAbsent(player.getInstance(), ignored -> new ArrayList<>()).add(player);
        });
        Set<Key> visible = new HashSet<>();
        for (var definition : definitions) {
            var style = switch (definition.type()) {
                case BOSS -> Style.BOSS;
                case DUNGEON -> Style.DUNGEON;
                default -> null;
            };
            if (style == null) continue;
            var key = new Key(definition.type(), definition.id());
            var entrance = definition.entrance();
            var world = resolve.apply(entrance.world());
            if (world == null || !byWorld.containsKey(world)) continue;
            var origin = entrance.position();
            var chunk = world.getChunkAt(origin);
            if (chunk == null || !chunk.isLoaded()) continue;
            long index = CoordConversion.chunkIndex(origin.chunkX(), origin.chunkZ());
            var viewers = new HashSet<Player>();
            for (Player viewer : byWorld.get(world)) {
                if (sent.get(viewer).values().contains(index)
                        && viewer.getPosition().distanceSquared(origin) <= style.rangeSquared) viewers.add(viewer);
            }
            if (viewers.isEmpty()) continue;
            var position = new Position(world, origin);
            Reception reception = receptions.get(key);
            if (reception == null || !reception.position.equals(position)) {
                if (reception != null) reception.clear();
                reception = new Reception(position, style);
                receptions.put(key, reception);
            }
            reception.update(viewers, definition);
            visible.add(key);
        }
        receptions.entrySet().removeIf(entry -> {
            if (visible.contains(entry.getKey())) return false;
            entry.getValue().clear();
            return true;
        });
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (task != null) {
            task.cancel();
            MinecraftServer.getGlobalEventHandler().removeChild(events);
        }
        receptions.values().forEach(Reception::clear);
        receptions.clear();
        sent.clear();
    }

    private record Model(List<ServerPacket> spawn, DestroyEntitiesPacket destroy) {}
    private record View(Model model, Component prompt) {}

    private final class Reception {
        private final Position position;
        private final Map<Player, View> viewers = new HashMap<>();
        private final Entity label = new Entity(EntityType.TEXT_DISPLAY);
        private final SpawnEntityPacket labelSpawn;
        private final DestroyEntitiesPacket labelDestroy = new DestroyEntitiesPacket(label.getEntityId());
        private final Model javaModel;
        private final Model bedrockModel;

        public Reception(Position position, Style style) {
            this.position = position;
            var marker = new Entity(EntityType.TEXT_DISPLAY);
            var fallback = new ItemEntity(ItemStack.of(style.fallback));
            marker.setNoGravity(true);
            fallback.setNoGravity(true);
            int yaw = Math.floorMod(Math.round((position.origin().yaw() % 360f) * 10f), 3600);
            long bits = ((long) yaw << 40) | ((long) style.wireId << 32);
            var origin = position.origin().withView(0, 0);
            bedrockModel = new Model(List.of(bedrockSpawn(marker, origin, bits), marker.getMetadataPacket(),
                    bedrockSpawn(fallback, origin.add(0, .7, 0), bits), fallback.getMetadataPacket()),
                    new DestroyEntitiesPacket(List.of(marker.getEntityId(), fallback.getEntityId())));

            var item = new Entity(EntityType.ITEM_DISPLAY);
            double halfAngle = Math.toRadians(-yaw / 10.0) / 2;
            item.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, style.itemModel));
                meta.setLeftRotation(new float[]{0f, (float) Math.sin(halfAngle), 0f, (float) Math.cos(halfAngle)});
            });
            javaModel = new Model(List.of(spawn(item, origin, item.getUuid()), item.getMetadataPacket()),
                    new DestroyEntitiesPacket(item.getEntityId()));

            label.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setShadow(true);
                meta.setLineWidth(300);
            });
            labelSpawn = spawn(label, origin.add(0, style.promptHeight, 0), label.getUuid());
        }

        public void update(Set<Player> next, Definition definition) {
            for (var viewer : List.copyOf(viewers.keySet())) {
                if (!next.contains(viewer)) hide(viewer, true);
            }
            for (Player viewer : next) {
                Model model = null;
                if (BedrockInventoryBridge.isBedrock(viewer)) model = bedrockModel;
                else if (javaPackReady.test(viewer)) model = javaModel;
                Component prompt = promptText.apply(viewer, definition);
                View old = viewers.get(viewer);
                if (old != null && old.model() == model && old.prompt().equals(prompt)) continue;
                if (old == null || old.model() != model) {
                    if (old != null && old.model() != null) viewer.sendPacket(old.model().destroy());
                    if (model != null) viewer.sendPackets(model.spawn());
                }
                if (old == null || !old.prompt().equals(prompt)) {
                    if (old == null) viewer.sendPacket(labelSpawn);
                    ((TextDisplayMeta) label.getEntityMeta()).setText(prompt);
                    viewer.sendPacket(label.getMetadataPacket());
                }
                viewers.put(viewer, new View(model, prompt));
            }
        }

        private static SpawnEntityPacket bedrockSpawn(Entity entity, Pos point, long payload) {
            int id = entity.getEntityId();
            return spawn(entity, point, new UUID(RECEPTION_TAG, payload | Integer.toUnsignedLong(id)));
        }

        private static SpawnEntityPacket spawn(Entity entity, Pos point, UUID uuid) {
            return new SpawnEntityPacket(entity.getEntityId(), uuid, entity.getEntityType(), point, 0f, 0, Vec.ZERO);
        }

        public void hide(Player viewer, boolean sendDestroy) {
            View old = viewers.remove(viewer);
            if (old == null || !sendDestroy || viewer.isRemoved()) return;
            viewer.sendPacket(labelDestroy);
            if (old.model() != null) viewer.sendPacket(old.model().destroy());
        }

        public void clear() {
            for (Player viewer : List.copyOf(viewers.keySet())) hide(viewer, true);
        }
    }
}
