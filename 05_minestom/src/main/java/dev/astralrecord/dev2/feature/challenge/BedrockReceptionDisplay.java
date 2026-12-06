package dev.astralrecord.dev2.feature.challenge;

import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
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
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** ボス・ダンジョン受付の統合版専用装飾。世界や参加判定には実体を追加しない。 */
public final class BedrockReceptionDisplay implements AutoCloseable {
    private static final long RECEPTION_TAG = 0x4153545245435054L;
    // 旧Paper・Geyserの受付表示契約。挑戦そのものの距離条件とは別。
    private enum Style {
        BOSS(0, 64 * 64, Material.IRON_SWORD),
        DUNGEON(1, 48 * 48, Material.OBSIDIAN);

        final int wireId;
        final int rangeSquared;
        final Material fallback;

        Style(int wireId, int rangeSquared, Material fallback) {
            this.wireId = wireId;
            this.rangeSquared = rangeSquared;
            this.fallback = fallback;
        }
    }

    private record Key(ChallengeType type, String id) {}

    private final EventNode<Event> events = EventNode.all("bedrock-challenge-reception");
    private final Map<Player, Chunks> sent = new HashMap<>();
    private final Map<Key, Reception> receptions = new HashMap<>();
    private Task task;
    private boolean closed;

    private record Chunks(Instance world, Set<Long> values) {}
    private record Position(Instance world, Pos origin) {}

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

    synchronized void chunkSent(Player player, int x, int z) {
        if (closed || !BedrockInventoryBridge.isBedrock(player) || player.getInstance() == null) return;
        Chunks chunks = sent.compute(player, (ignored, old) -> old != null && old.world() == player.getInstance()
                ? old : new Chunks(player.getInstance(), new HashSet<>()));
        chunks.values().add(CoordConversion.chunkIndex(x, z));
    }

    synchronized void chunkDiscarded(Player player, int x, int z) {
        Chunks chunks = sent.get(player);
        if (chunks != null && chunks.world() == player.getInstance())
            chunks.values().remove(CoordConversion.chunkIndex(x, z));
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
            if (reception.viewers.remove(player) && sendDestroy) reception.destroy(player);
        }
    }

    synchronized void sync(Collection<Definition> definitions, Function<String, Instance> resolve) {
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
            reception.update(viewers);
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

    private static final class Reception {
        private final Position position;
        private final Set<Player> viewers = new HashSet<>();
        // IDはMinestomの通常アロケータから取るが、どちらもワールドに配置しない。
        private final Entity marker = new Entity(EntityType.TEXT_DISPLAY);
        private final Entity fallback;
        private final List<SpawnEntityPacket> spawns;

        Reception(Position position, Style style) {
            this.position = position;
            fallback = new ItemEntity(ItemStack.of(style.fallback));
            marker.setNoGravity(true);
            fallback.setNoGravity(true);
            int yaw = Math.floorMod(Math.round((position.origin().yaw() % 360f) * 10f), 3600);
            long bits = ((long) yaw << 40) | ((long) style.wireId << 32);
            var origin = position.origin().withView(0, 0);
            spawns = List.of(spawn(marker, origin, bits), spawn(fallback, origin.add(0, .7, 0), bits));
        }

        void update(Set<Player> next) {
            viewers.removeIf(viewer -> {
                if (next.contains(viewer)) return false;
                destroy(viewer);
                return true;
            });
            for (Player viewer : next) {
                if (!viewers.add(viewer)) continue;
                viewer.sendPackets(spawns.getFirst(), marker.getMetadataPacket(),
                        spawns.getLast(), fallback.getMetadataPacket());
            }
        }

        private static SpawnEntityPacket spawn(Entity entity, Pos point, long payload) {
            int id = entity.getEntityId();
            return new SpawnEntityPacket(id, new UUID(RECEPTION_TAG, payload | Integer.toUnsignedLong(id)),
                    entity.getEntityType(), point, 0f, 0, Vec.ZERO);
        }

        void destroy(Player viewer) {
            if (!viewer.isRemoved())
                viewer.sendPacket(new DestroyEntitiesPacket(List.of(marker.getEntityId(), fallback.getEntityId())));
        }

        void clear() {
            viewers.forEach(this::destroy);
            viewers.clear();
        }
    }
}
