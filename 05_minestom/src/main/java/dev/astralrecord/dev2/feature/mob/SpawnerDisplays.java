package dev.astralrecord.dev2.feature.mob;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import java.util.function.Supplier;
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
    private static final System.Logger LOG = System.getLogger(SpawnerDisplays.class.getName());

    public enum Mode { NORMAL, LIGHT, OFF }

    public record Site(Instance instance, Pos center, Material material, Component label) {}

    public interface ModeStore {
        Mode read(UUID playerId) throws IOException;
        void save(UUID playerId, Mode mode) throws IOException;
    }

    private final Supplier<List<Site>> mobs;
    private final Supplier<List<Site>> gatherings;
    private final Predicate<Player> eligible;
    private final ModeStore store;
    private final ExecutorService settings = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon(true).name("astral-spawner-display-settings").factory());
    private final Map<Player, Viewer> viewers = new HashMap<>();
    private final EventNode<Event> events = EventNode.all("spawner-displays");
    private Task task;
    private long cycle;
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
                () -> refresh(MinecraftServer.getConnectionManager().getOnlinePlayers()), TaskSchedule.nextTick(),
                TaskSchedule.tick(PERIOD));
    }

    public synchronized CompletableFuture<Void> changeMode(Player player, Mode mode) {
        if (closed || !canDisplay(player)) {
            return CompletableFuture.failedFuture(new IOException("スポナー表示を変更できません"));
        }
        var viewer = viewers.computeIfAbsent(player, ignored -> new Viewer());
        // 同じプレイヤーが続けて切り替えた場合は、入力順に設定を書き込む。
        return CompletableFuture.runAsync(() -> {
            try {
                store.save(player.getUuid(), mode);
            } catch (IOException | RuntimeException failure) {
                throw new CompletionException(failure);
            }
        }, settings).thenCompose(ignored -> applyMode(player, viewer, mode));
    }

    private CompletableFuture<Void> applyMode(Player player, Viewer viewer, Mode mode) {
        var result = new CompletableFuture<Void>();
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            synchronized (this) {
                if (!closed && viewers.get(player) == viewer) {
                    viewer.mode = mode;
                    if (canDisplay(player)) render(player, viewer, mobs.get(), gatherings.get(), false);
                }
            }
            result.complete(null);
        });
        return result;
    }

    synchronized void refresh(Iterable<Player> players) {
        if (closed) return;
        cycle++;
        viewers.entrySet().removeIf(entry -> {
            var player = entry.getKey();
            if (canDisplay(player)) return false;
            clear(player, entry.getValue());
            return true;
        });
        var mobSites = mobs.get();
        var gatheringSites = gatherings.get();
        for (Player player : players) {
            if (!canDisplay(player)) continue;
            var viewer = viewers.computeIfAbsent(player, ignored -> new Viewer());
            if (viewer.mode != null) {
                render(player, viewer, mobSites, gatheringSites, true);
            } else if (!viewer.loading && cycle >= viewer.retryAfter) {
                loadMode(player, viewer);
            }
        }
    }

    private void loadMode(Player player, Viewer viewer) {
        viewer.loading = true;
        CompletableFuture.supplyAsync(() -> {
            try {
                return store.read(player.getUuid());
            } catch (IOException | RuntimeException failed) {
                throw new CompletionException(failed);
            }
        }, settings).whenComplete((mode, failure) -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            synchronized (this) {
                if (closed || viewers.get(player) != viewer) return;
                viewer.loading = false;
                if (failure == null && mode != null) {
                    if (viewer.mode == null) viewer.mode = mode;
                    if (canDisplay(player)) render(player, viewer, mobs.get(), gatherings.get(), false);
                } else {
                    viewer.retryAfter = cycle + 5;
                    LOG.log(System.Logger.Level.WARNING, "スポナー表示の設定を読み込めませんでした。");
                }
            }
        }));
    }

    private boolean canDisplay(Player player) {
        return player.isOnline() && player.isActive() && player.getInstance() != null && eligible.test(player);
    }

    private static void render(Player player, Viewer viewer, List<Site> mobs, List<Site> gatherings, boolean particles) {
        if (viewer.mode == Mode.OFF) {
            clear(player, viewer);
            return;
        }
        renderSites(player, viewer.mode, viewer.mobs, mobs, particles);
        renderSites(player, viewer.mode, viewer.gatherings, gatherings, particles);
    }

    private static void renderSites(Player player, Mode mode, Map<Site, Display> shown, List<Site> sites,
                                    boolean emitParticles) {
        var instance = player.getInstance();
        Pos position = player.getPosition();
        List<Site> selected = sites.stream()
                .filter(site -> site.instance() == instance && site.material().block() != null)
                .filter(site -> site.center().distanceSquared(position) <= BLOCK_DISTANCE_SQUARED)
                .filter(site -> instance.isChunkLoaded(site.center()))
                .sorted(Comparator.comparingDouble(site -> site.center().distanceSquared(position)))
                .distinct().limit(MAX_BLOCKS).toList();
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
        settings.shutdownNow();
        viewers.forEach(SpawnerDisplays::clear);
        viewers.clear();
    }

    private static final class Viewer {
        final Map<Site, Display> mobs = new HashMap<>();
        final Map<Site, Display> gatherings = new HashMap<>();
        Mode mode;
        boolean loading;
        long retryAfter;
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
