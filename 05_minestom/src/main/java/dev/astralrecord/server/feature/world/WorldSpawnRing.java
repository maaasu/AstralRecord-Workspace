package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** ワールドマスターで指定されたスポーンの近傍に周回パーティクルと帰還案内テキストを表示する。 */
public final class WorldSpawnRing implements AutoCloseable {
    private static final int PERIOD = 5;
    private static final int NORMAL_POINTS = 6;
    private static final double VIEW_RADIUS_SQUARED = 64.0 * 64.0;
    private static final double PROMPT_HEIGHT = 2.35;
    private static final String RETURN_PROMPT_KEY = "spawn_world_return_prompt";

    private record ReturnPrompt(InstanceContainer instance, Pos position, Entity entity,
                                CompletableFuture<Void> mounted) {
        void remove() {
            entity.remove();
            if (mounted != null && !mounted.isDone()) {
                mounted.whenComplete((ignored, failure) -> entity.remove());
            }
        }
    }

    private final Worlds worlds;
    private final MessageCatalog messages;
    private final EventListener<PlayerTickEvent> tickListener;
    private final Runnable layoutListener = this::syncReturnPrompts;
    private final Map<String, ReturnPrompt> returnPrompts = new HashMap<>();
    private long syncGeneration;
    private boolean closed;

    private WorldSpawnRing(Worlds worlds, MessageCatalog messages) {
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.tickListener = EventListener.of(PlayerTickEvent.class, event -> {
            var player = event.getPlayer();
            long tick = player.getAliveTicks();
            if (tick % PERIOD != 0) return;
            var spawn = worlds.particleSpawn(player.getInstance());
            if (!inRange(spawn, player.getPosition())) return;
            // 通常の送信経路でプレイヤー設定のパーティクル密度が適用される。
            points(spawn, tick / PERIOD).forEach(point ->
                    player.sendPacket(new ParticlePacket(Particle.END_ROD, point, Vec.ZERO, 0f, 1)));
        });
    }

    public static WorldSpawnRing register(Worlds worlds, MessageCatalog messages) {
        var ring = new WorldSpawnRing(worlds, messages);
        ring.start();
        return ring;
    }

    private void start() {
        MinecraftServer.getGlobalEventHandler().addListener(tickListener);
        // 先に通知登録してから初回同期することで、起動直後のリロード取りこぼしを防ぐ。
        worlds.onLayoutChanged(layoutListener);
        syncReturnPrompts();
    }

    private synchronized void syncReturnPrompts() {
        if (closed) return;
        long generation = ++syncGeneration;
        Map<String, Worlds.ManagedWorld> desired = worlds.sneakReturnParticleSpawns();
        returnPrompts.entrySet().removeIf(entry -> {
            var target = desired.get(entry.getKey());
            var prompt = entry.getValue();
            if (target != null
                    && prompt.instance() == target.instance()
                    && prompt.position().equals(promptPosition(target.spawn()))
                    && prompt.entity().isActive()
                    && !prompt.entity().isRemoved()) {
                return false;
            }
            prompt.remove();
            return true;
        });
        for (var entry : desired.entrySet()) {
            String worldId = entry.getKey();
            if (returnPrompts.containsKey(worldId)) continue;
            InstanceContainer instance = entry.getValue().instance();
            if (!instance.isRegistered()) continue;
            Pos position = promptPosition(entry.getValue().spawn());
            if (instance.isChunkLoaded(position)) {
                mountReturnPrompt(worldId, instance, position);
            } else {
                instance.loadChunk(position).whenComplete((chunk, failure) -> {
                    if (failure != null) {
                        ServerExceptions.report("WorldSpawnRing#loadChunk(" + worldId + ")", failure);
                        return;
                    }
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() ->
                            mountReturnPromptIfCurrent(worldId, instance, position, generation));
                });
            }
        }
    }

    private synchronized void mountReturnPromptIfCurrent(
            String worldId, InstanceContainer instance, Pos position, long generation) {
        if (closed || syncGeneration != generation || returnPrompts.containsKey(worldId)) return;
        if (!instance.isRegistered() || !instance.isChunkLoaded(position)) return;
        mountReturnPrompt(worldId, instance, position);
    }

    private void mountReturnPrompt(String worldId, InstanceContainer instance, Pos position) {
        Entity entity = createReturnPromptEntity();
        try {
            var mounted = entity.setInstance(instance, position);
            if (mounted == null) {
                entity.remove();
                return;
            }
            var prompt = new ReturnPrompt(instance, position, entity, mounted);
            returnPrompts.put(worldId, prompt);
            mounted.whenComplete((ignored, failure) -> {
                if (failure != null) {
                    ServerExceptions.report("WorldSpawnRing#mountReturnPrompt(" + worldId + ")", failure);
                    removePromptIfSame(worldId, prompt);
                }
            });
        } catch (RuntimeException failure) {
            ServerExceptions.report("WorldSpawnRing#mountReturnPrompt(" + worldId + ")", failure);
            entity.remove();
        }
    }

    private synchronized void removePromptIfSame(String worldId, ReturnPrompt prompt) {
        returnPrompts.remove(worldId, prompt);
        prompt.entity().remove();
    }

    private Entity createReturnPromptEntity() {
        var entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.setHasPhysics(false);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(messages.component("ja", RETURN_PROMPT_KEY));
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setLineWidth(240);
            // プロトコルの viewRange は 64 ブロック単位（パーティクル表示範囲と揃える）。
            meta.setViewRange(1f);
            meta.setShadow(true);
            meta.setSeeThrough(false);
        });
        return entity;
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        syncGeneration++;
        worlds.removeLayoutListener(layoutListener);
        MinecraftServer.getGlobalEventHandler().removeListener(tickListener);
        returnPrompts.values().forEach(ReturnPrompt::remove);
        returnPrompts.clear();
    }

    static Pos promptPosition(Pos spawn) {
        return spawn.add(0, PROMPT_HEIGHT, 0).withView(0, 0);
    }

    static boolean inRange(Pos spawn, Pos viewer) {
        return spawn != null && spawn.distanceSquared(viewer) <= VIEW_RADIUS_SQUARED;
    }

    static List<Pos> points(Pos center, long frame) {
        double angle = frame * .22;
        double radius = 1.5 + Math.sin(angle * .65) * .12;
        return IntStream.range(0, NORMAL_POINTS).mapToObj(i -> {
            double step = angle + Math.PI * 2 * i / NORMAL_POINTS;
            return center.add(Math.cos(step) * radius, 1.15 + Math.sin(angle * 1.4 + i * .9) * .25,
                    Math.sin(step) * radius);
        }).toList();
    }
}
