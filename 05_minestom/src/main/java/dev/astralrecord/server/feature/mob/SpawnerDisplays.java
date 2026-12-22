package dev.astralrecord.server.feature.mob;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerChunkUnloadEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** Mob と採集の管理表示を、表示権限のある本人にだけ送る。 */
public final class SpawnerDisplays implements AutoCloseable {
    private static final int PERIOD = 40;
    private static final int MAX_BLOCKS = 64;
    private static final int MAX_LABELS = 8;
    private static final int MAX_PARTICLES = 4;
    private static final int BLOCK_DISTANCE_SQUARED = 32 * 32;
    private static final int DETAIL_DISTANCE_SQUARED = 8 * 8;
    private static final PerfSection PERF_DISPLAY = Perf.section("mob.spawner_display");

    public enum Mode { NORMAL, LIGHT, OFF }

    public record Site(Instance instance, Pos center, Material material, Component label) {}

    public interface ModeStore {
        Mode read(Player player);
        CompletableFuture<Void> save(Player player, Mode mode);
    }

    private final Supplier<List<Site>> mobs;
    private final Supplier<List<Site>> gatherings;
    private final Predicate<Player> eligible;
    private final ModeStore store;
    private final Map<Player, Viewer> viewers = new HashMap<>();
    private final EventNode<Event> events = EventNode.all("spawner-displays");
    private Task task;
    private boolean closed;

    public SpawnerDisplays(Supplier<List<Site>> mobs, Supplier<List<Site>> gatherings, Predicate<Player> eligible,
                           ModeStore store) {
        this.mobs = mobs;
        this.gatherings = gatherings;
        this.eligible = eligible;
        this.store = store;
    }

    public synchronized void start() {
        if (closed || task != null) return;
        events.addListener(PlayerDisconnectEvent.class, event -> forget(event.getPlayer()));
        events.addListener(PlayerSpawnEvent.class, event -> clearPlayer(event.getPlayer()));
        events.addListener(PlayerChunkUnloadEvent.class, this::unloadChunk);
        MinecraftServer.getGlobalEventHandler().addChild(events);
        task = MinecraftServer.getSchedulerManager().scheduleTask(
                PERF_DISPLAY.wrap(() -> refresh(MinecraftServer.getConnectionManager().getOnlinePlayers())),
                TaskSchedule.nextTick(), TaskSchedule.tick(PERIOD));
    }

    public synchronized CompletableFuture<Void> changeMode(Player player, Mode mode) {
        if (closed || !canDisplay(player)) {
            return CompletableFuture.failedFuture(new IOException("スポナー表示を変更できません"));
        }
        return store.save(player, mode).thenCompose(ignored -> {
            var result = new CompletableFuture<Void>();
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                settingsUpdated(player);
                result.complete(null);
            });
            return result;
        });
    }

    public synchronized void settingsUpdated(Player player) {
        if (closed || !canDisplay(player)) return;
        var viewer = viewers.computeIfAbsent(player, ignored -> new Viewer());
        render(player, viewer, store.read(player), mobs.get(), gatherings.get(), false);
    }

    synchronized void refresh(Iterable<Player> players) {
        if (closed) return;
        viewers.entrySet().removeIf(entry -> {
            var player = entry.getKey();
            if (canDisplay(player)) return false;
            clear(player, entry.getValue());
            return true;
        });
        List<Player> eligiblePlayers = null;
        for (Player player : players) {
            if (!canDisplay(player)) continue;
            if (eligiblePlayers == null) eligiblePlayers = new ArrayList<>();
            eligiblePlayers.add(player);
        }
        if (eligiblePlayers == null) return;
        var mobSites = mobs.get();
        var gatheringSites = gatherings.get();
        for (Player player : eligiblePlayers) {
            var viewer = viewers.computeIfAbsent(player, ignored -> new Viewer());
            render(player, viewer, store.read(player), mobSites, gatheringSites, true);
        }
    }

    private boolean canDisplay(Player player) {
        return player.isOnline() && player.isActive() && player.getInstance() != null && eligible.test(player);
    }

    private static void render(Player player, Viewer viewer, Mode mode, List<Site> mobs, List<Site> gatherings, boolean particles) {
        if (mode == null || mode == Mode.OFF) {
            clear(player, viewer);
            return;
        }
        renderSites(player, mode, viewer.mobs, mobs, particles);
        renderSites(player, mode, viewer.gatherings, gatherings, particles);
    }

    private static void renderSites(Player player, Mode mode, Map<Site, Display> shown, List<Site> sites,
                                    boolean emitParticles) {
        var instance = player.getInstance();
        Pos position = player.getPosition();
        var candidates = new ArrayList<Site>();
        for (int i = 0; i < sites.size(); i++) {
            Site site = sites.get(i);
            if (site.instance() != instance || site.material().block() == null) continue;
            if (site.center().distanceSquared(position) > BLOCK_DISTANCE_SQUARED) continue;
            if (!instance.isChunkLoaded(site.center())) continue;
            candidates.add(site);
        }
        if (candidates.size() > 1) {
            candidates.sort(Comparator.comparingDouble(site -> site.center().distanceSquared(position)));
        }
        Set<Site> selected = new LinkedHashSet<>(Math.min(MAX_BLOCKS, candidates.size()) * 2 + 1);
        for (int i = 0; i < candidates.size() && selected.size() < MAX_BLOCKS; i++) {
            selected.add(candidates.get(i));
        }
        shown.entrySet().removeIf(entry -> {
            if (selected.contains(entry.getKey())) return false;
            entry.getValue().destroy(player);
            return true;
        });
        int labels = 0;
        int particles = 0;
        for (Site site : selected) {
            Display display = shown.computeIfAbsent(site, ignored -> new Display(showBlock(player, site)));
            boolean detail = mode == Mode.NORMAL && site.center().distanceSquared(position) <= DETAIL_DISTANCE_SQUARED;
            if (detail && labels < MAX_LABELS) {
                if (display.label == 0) display.label = showLabel(player, site);
                labels++;
            } else {
                display.hideLabel(player);
            }
            if (detail && emitParticles && particles++ < MAX_PARTICLES) {
                player.sendPacket(new ParticlePacket(Particle.ENCHANT, site.center().add(0d, .75d, 0d),
                        new Vec(.25d, .2d, .25d), .03f, 8));
            }
        }
    }

    private static int showBlock(Player player, Site site) {
        var display = new Entity(EntityType.BLOCK_DISPLAY);
        display.editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setBlockState(site.material().block());
            meta.setScale(new Vec(.75d, .75d, .75d));
        });
        return show(player, display, site.center().add(-.375d, .05d, -.375d));
    }

    private static int showLabel(Player player, Site site) {
        var display = new Entity(EntityType.TEXT_DISPLAY);
        display.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(site.label());
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setScale(new Vec(.8d, .8d, .8d));
        });
        return show(player, display, site.center().add(0d, 1.05d, 0d));
    }

    private static int show(Player player, Entity entity, Pos position) {
        // 世界には登録せず、通常のエンティティと衝突しない ID を割り当てて本人にだけ表示する。
        player.sendPacket(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), entity.getEntityType(),
                position, 0f, 0, Vec.ZERO));
        player.sendPacket(entity.getMetadataPacket());
        return entity.getEntityId();
    }

    private synchronized void clearPlayer(Player player) {
        var viewer = viewers.get(player);
        if (viewer != null) clear(player, viewer);
    }

    private synchronized void forget(Player player) {
        var viewer = viewers.remove(player);
        if (viewer != null) clear(player, viewer);
    }

    private synchronized void unloadChunk(PlayerChunkUnloadEvent event) {
        Player player = event.getPlayer();
        var viewer = viewers.get(player);
        if (viewer == null) return;
        for (var displays : List.of(viewer.mobs, viewer.gatherings)) {
            displays.entrySet().removeIf(entry -> {
                Pos at = entry.getKey().center();
                boolean unloading = at.chunkX() == event.getChunkX() && at.chunkZ() == event.getChunkZ();
                if (unloading) entry.getValue().destroy(player);
                return unloading;
            });
        }
    }

    private static void clear(Player player, Viewer viewer) {
        var entities = new ArrayList<Integer>();
        for (var displays : List.of(viewer.mobs, viewer.gatherings)) {
            for (var display : displays.values()) {
                entities.add(display.block);
                if (display.label != 0) entities.add(display.label);
            }
            displays.clear();
        }
        if (!entities.isEmpty() && player.isOnline()) player.sendPacket(new DestroyEntitiesPacket(List.copyOf(entities)));
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (task != null) task.cancel();
        MinecraftServer.getGlobalEventHandler().removeChild(events);
        viewers.forEach(SpawnerDisplays::clear);
        viewers.clear();
    }

    private static final class Viewer {
        final Map<Site, Display> mobs = new HashMap<>();
        final Map<Site, Display> gatherings = new HashMap<>();
    }

    private static final class Display {
        final int block;
        int label;

        Display(int block) { this.block = block; }

        void hideLabel(Player player) {
            if (label == 0) return;
            player.sendPacket(new DestroyEntitiesPacket(label));
            label = 0;
        }

        void destroy(Player player) {
            List<Integer> entities = label == 0 ? List.of(block) : List.of(block, label);
            player.sendPacket(new DestroyEntitiesPacket(entities));
        }
    }
}
