package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.ServerExceptions;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import dev.astralrecord.server.infrastructure.perf.Perf;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.world.DimensionType;

/** 起動時のスポナー配置に従って出現したMobの同時上限と寿命を管理する。 */
public final class CombatMobs implements AutoCloseable {
    private static final int STEP = 5;
    private static final long LOOT_RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final System.Logger LOG = System.getLogger(CombatMobs.class.getName());
    private static final int SPAWN_ATTEMPTS_PER_STEP = 2;
    private static final int SEARCH_COLUMNS = 6;
    private static final int OUT_OF_RANGE_MARGIN = 16;

    private List<Site> sites;
    private Map<Instance, List<Site>> sitesByInstance;
    private final Predicate<Player> eligible;
    private final Function<Player, CombatDefense> playerDefense;
    private Function<Player, Map<String, Double>> fieldSpellStats;
    private Function<Player, Map<String, Double>> fieldConditionStats;
    private final Function<String, Instance> worldLookup;
    private final Predicate<Instance> overworld;
    private final MasterData.Source source;
    private final LongSupplier nanoTime;
    private final ExecutorService loader = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon(true).name("astral-mob-reload").factory());
    private final List<Spawned> manual = new ArrayList<>();
    private final EventNode<Event> placementGuards = EventNode.all("mob-spawner-placements");
    private volatile MobMaster.Snapshot published;
    private volatile List<SpawnerDisplays.Site> cachedDisplaySites = List.of();
    private volatile MobRegions regions = MobRegions.EMPTY;
    private CompletableFuture<?> reloads = CompletableFuture.completedFuture(null);
    private Task task;
    private volatile boolean closed;
    private long tick;
    private final AtomicLong placementReads = new AtomicLong();
    private long placementRevision = Long.MIN_VALUE;
    private long publishedPlacementRead;
    private JsonObject pendingLootPlacements;
    private long nextLootRetry;
    private int firstSite;

    private record SpawnContext(List<Player> players, long time, boolean overworld) {}

    private record PlacementUpdate(long revision, long readOrder, MobMaster.Snapshot masters, JsonObject pendingLootPlacements) {}

    public CombatMobs(Worlds worlds, JsonObject placements, MasterData.Source source) throws IOException {
        this(worlds, placements, source, player -> true, player -> CombatDefense.NONE);
    }

    public CombatMobs(Worlds worlds, JsonObject placements, MasterData.Source source, Predicate<Player> eligible,
                      Function<Player, CombatDefense> playerDefense) throws IOException {
        this(worlds::findInstance, placements, source, eligible, playerDefense, System::nanoTime, instance -> {
            String id = worlds.id(instance);
            return id != null && worlds.isOverworld(id);
        });
    }

    public CombatMobs(Worlds worlds, JsonObject placements, MasterData.Source source, Predicate<Player> eligible,
                      Function<Player, CombatDefense> playerDefense,
                      Function<Player, Map<String, Double>> fieldSpellStats) throws IOException {
        this(worlds, placements, source, eligible, playerDefense);
        this.fieldSpellStats = java.util.Objects.requireNonNull(fieldSpellStats);
    }

    public CombatMobs(Worlds worlds, JsonObject placements, MasterData.Source source, Predicate<Player> eligible,
                      Function<Player, CombatDefense> playerDefense,
                      Function<Player, Map<String, Double>> fieldSpellStats,
                      Function<Player, Map<String, Double>> fieldConditionStats) throws IOException {
        this(worlds, placements, source, eligible, playerDefense, fieldSpellStats);
        this.fieldConditionStats = java.util.Objects.requireNonNull(fieldConditionStats);
    }

    CombatMobs(Function<String, Instance> worldLookup, JsonObject placements, MasterData.Source source,
               Predicate<Player> eligible, Function<Player, CombatDefense> playerDefense, LongSupplier nanoTime) throws IOException {
        this(worldLookup, placements, source, eligible, playerDefense, nanoTime, CombatMobs::dimensionOverworld);
    }

    private CombatMobs(Function<String, Instance> worldLookup, JsonObject placements, MasterData.Source source,
                       Predicate<Player> eligible, Function<Player, CombatDefense> playerDefense, LongSupplier nanoTime,
                       Predicate<Instance> overworld) throws IOException {
        this.worldLookup = worldLookup;
        this.overworld = overworld;
        this.nanoTime = nanoTime;
        this.source = source;
        this.eligible = eligible;
        this.playerDefense = playerDefense;
        var initial = preparePlacementUpdate(placements);
        sites = List.of();
        publish(initial, null);
    }

    CombatMobs(List<MobMaster.Placement> placements, Predicate<Player> eligible,
               Function<Player, CombatDefense> playerDefense) {
        this(placements, eligible, playerDefense, CombatMobs::dimensionOverworld);
    }

    CombatMobs(List<MobMaster.Placement> placements, Predicate<Player> eligible,
               Function<Player, CombatDefense> playerDefense, Predicate<Instance> overworld) {
        replaceSites(placements.stream().map(Site::new).toList());
        this.eligible = eligible;
        this.playerDefense = playerDefense;
        this.overworld = overworld;
        worldLookup = null;
        source = null;
        nanoTime = System::nanoTime;
        published = MobMaster.Snapshot.EMPTY;
    }

    private static boolean dimensionOverworld(Instance instance) {
        return DimensionType.OVERWORLD.equals(instance.getDimensionType());
    }

    public synchronized void start() {
        if (closed || task != null) return;
        MinecraftServer.getGlobalEventHandler().addChild(placementGuards);
        task = MinecraftServer.getSchedulerManager().scheduleTask(
                Perf.section("mob.spawner").wrap(this::update), TaskSchedule.nextTick(), TaskSchedule.tick(STEP));
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (task != null) task.cancel();
        MinecraftServer.getGlobalEventHandler().removeChild(placementGuards);
        loader.shutdownNow();
        sites.forEach(Site::clear);
        manual.forEach(spawn -> spawn.mob().remove());
        manual.clear();
    }

    void protectSpawnerPlacements(Consumer<Player> notifyReadOnly) {
        placementGuards.addListener(PlayerBlockInteractEvent.class, event -> {
            if (!MobCommands.isSpawnerTool(event.getPlayer().getItemInHand(event.getHand()))) return;
            event.setCancelled(true);
            event.setBlockingItemUse(true);
            notifyReadOnly.accept(event.getPlayer());
        });
        placementGuards.addListener(PlayerBlockPlaceEvent.class, event -> {
            if (!MobCommands.isSpawnerTool(event.getPlayer().getItemInHand(event.getHand()))) return;
            event.setCancelled(true);
            notifyReadOnly.accept(event.getPlayer());
        });
        placementGuards.addListener(PlayerBlockBreakEvent.class, event -> {
            if (!hasSpawnerAt(event.getInstance(), event.getBlockPosition())) return;
            event.setCancelled(true);
            notifyReadOnly.accept(event.getPlayer());
        });
    }

    private boolean hasSpawnerAt(Instance world, Point location) {
        return published.locations().stream().anyMatch(placement -> placement.instance() == world
                && placement.origin().sameBlock(location));
    }

    /** 読み込めたスナップショットだけを適用し、同じ定義の配置と出現済み個体を引き継ぐ。 */
    public synchronized CompletableFuture<Integer> refreshPlacements(PlacementSource placements) {
        return refreshPlacements(placements, null);
    }

    private CompletableFuture<Integer> refreshPlacements(PlacementSource placements, JsonObject retryOf) {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Mobサービスが終了しています"));
        var result = reloads.handleAsync((ignored, previousFailure) -> {
            try {
                // 読み込みを直列化し、同時に走った要求が古い結果で新しい版を上書きすることを防ぐ。
                return preparePlacementUpdate(placements.read());
            } catch (IOException | RuntimeException failed) {
                throw new CompletionException(failed);
            }
        }, loader).thenCompose(next -> {
            var applied = new CompletableFuture<Integer>();
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                try {
                    applied.complete(publish(next, retryOf));
                } catch (RuntimeException failed) {
                    applied.completeExceptionally(failed);
                }
            });
            return applied;
        });
        reloads = result;
        return result;
    }

    @FunctionalInterface
    public interface PlacementSource { JsonObject read() throws IOException; }

    /** 配置を通信ワーカーで構築し、共通の公開処理だけを呼び出し元の tick に返す。 */
    public Runnable preparePlacementReload(JsonObject snapshot) throws IOException {
        PlacementUpdate update = preparePlacementUpdate(snapshot);
        return () -> publish(update, null);
    }

    /** 全配置の再読込で、他の配置と同じ版を適用できるか確認する。 */
    public synchronized void checkPlacementRevision(long revision) {
        if (closed || revision < placementRevision) throw new IllegalStateException("スポナー配置の版が変更されました");
    }

    private PlacementUpdate preparePlacementUpdate(JsonObject snapshot) throws IOException {
        // 同じ配置版でも、後から読んだ戦利品表で先に公開される場合がある。
        long readOrder = placementReads.incrementAndGet();
        var masters = MobMaster.load(snapshot.getAsJsonArray("placements"), worldLookup, source);
        return new PlacementUpdate(snapshot.get("revision").getAsLong(), readOrder, masters,
                masters.awaitingLoot() ? snapshot.deepCopy() : null);
    }

    private synchronized int publish(PlacementUpdate update, JsonObject retryOf) {
        if (closed) throw new IllegalStateException("Mobサービスが終了しています");
        if (update.revision() < placementRevision
                || update.revision() == placementRevision && update.readOrder() < publishedPlacementRead
                || retryOf != null && retryOf != pendingLootPlacements) {
            return published.mobs().size();
        }
        var next = update.masters();
        Map<String, Site> previous = new HashMap<>();
        for (Site site : sites) previous.put(site.placement.id(), site);
        var updated = new ArrayList<Site>();
        for (var placement : next.locations()) {
            var old = previous.get(placement.id());
            if (old != null && old.placement.canRetainMobs(placement)) {
                previous.remove(placement.id());
                old.placement = placement;
                updated.add(old);
            } else {
                updated.add(new Site(placement));
            }
        }
        previous.values().forEach(Site::clear);
        firstSite = 0;
        replaceSites(updated);
        published = next;
        cachedDisplaySites = buildDisplaySites(next);
        regions = MobRegions.build(next);
        placementRevision = update.revision();
        publishedPlacementRead = update.readOrder();
        pendingLootPlacements = update.pendingLootPlacements();
        if (pendingLootPlacements != null) nextLootRetry = nanoTime.getAsLong() + LOOT_RETRY_NANOS;
        return next.mobs().size();
    }

    public record RegionHud(String name, int level) {}

    public RegionHud regionHud(Instance instance, Pos point) {
        var region = regions.at(instance, point);
        return new RegionHud(region.name(), region.level());
    }

    public List<SpawnerDisplays.Site> displaySites() {
        return cachedDisplaySites;
    }

    private static List<SpawnerDisplays.Site> buildDisplaySites(MobMaster.Snapshot masters) {
        var locations = masters.locations();
        if (locations.isEmpty()) return List.of();
        var result = new ArrayList<SpawnerDisplays.Site>(locations.size());
        for (var location : locations) {
            var tool = masters.tools().get(location.template());
            Pos origin = location.origin();
            Pos center = new Pos(origin.blockX() + .5, origin.blockY(), origin.blockZ() + .5);
            result.add(new SpawnerDisplays.Site(location.instance(), center, tool.material(),
                    Component.text(tool.label().isBlank() ? "出現対象なし" : tool.label())));
        }
        return List.copyOf(result);
    }

    Collection<String> mobIds() { return published.mobs().keySet(); }

    List<String> mobSelectors(boolean spawnableOnly) {
        return published.mobs().values().stream()
                .filter(summary -> !spawnableOnly || summary.spawnable())
                .flatMap(summary -> summary.name().isBlank() || summary.id().equalsIgnoreCase(summary.name())
                        ? Stream.of(summary.id()) : Stream.of(summary.id(), summary.name(), summary.combinedName()))
                .filter(candidate -> !candidate.isBlank()).distinct().toList();
    }

    synchronized List<String> instanceIds() {
        return activeMobs().map(spawn -> spawn.mob().getUuid().toString()).toList();
    }

    Collection<String> spawnerIds() { return published.tools().keySet(); }

    int placementCount() { return published.locations().size(); }

    MobMaster.Tool tool(String id) { return published.tools().get(id); }

    /** TypeScript ボス・モブロジックから増援モブを指定座標へ召喚する。 */
    public CompletableFuture<CombatMob> spawnDynamicMinion(Instance world, String mobId, Pos position) {
        if (closed || world == null || mobId == null || mobId.isBlank() || position == null) {
            return CompletableFuture.completedFuture(null);
        }
        return resolveSpawn(mobId).thenCompose(definition -> {
            if (definition == null || closed) return CompletableFuture.completedFuture(null);
            return spawn(definition, world, position);
        });
    }

    CompletableFuture<MobMaster.FieldDefinition> resolveSpawn(String input) {
        String id = resolve(input, true);
        if (id == null) return CompletableFuture.completedFuture(null);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return MobMaster.lowestLevel(id, source);
            } catch (IOException | RuntimeException failed) {
                throw new CompletionException(failed);
            }
        }, loader);
    }

    synchronized CompletableFuture<CombatMob> spawn(MobMaster.FieldDefinition definition, Instance world, Pos position) {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Mobサービスが終了しています"));
        var result = register(definition, world, position);
        manual.add(result);
        return result.registration().thenApply(ignored -> result.mob());
    }

    synchronized int delete(String selector) {
        UUID uuid = null;
        try {
            uuid = UUID.fromString(selector);
        } catch (IllegalArgumentException ignored) {
            // UUID 以外の場合はテンプレート ID または表示名で照合する。
        }
        String id = uuid == null ? resolve(selector, false) : null;
        UUID targetUuid = uuid;
        var targets = activeMobs().map(Spawned::mob).filter(mob -> targetUuid != null
                ? mob.getUuid().equals(targetUuid) : mob.mobId().equals(id)).toList();
        targets.forEach(CombatMob::remove);
        return targets.size();
    }

    private String resolve(String input, boolean spawnableOnly) {
        var summaries = published.mobs().values();
        var matches = summaries.stream().filter(summary -> !spawnableOnly || summary.spawnable()).toList();
        for (var entry : matches) {
            if (entry.id().equalsIgnoreCase(input) || entry.combinedName().equalsIgnoreCase(input)
                    || (entry.id() + "(" + entry.name() + ")").equalsIgnoreCase(input)) return entry.id();
        }
        var named = matches.stream().filter(entry -> entry.name().equalsIgnoreCase(input)).limit(2).toList();
        return named.size() == 1 ? named.getFirst().id() : null;
    }

    private Stream<Spawned> activeMobs() {
        return Stream.concat(manual.stream(), sites.stream().flatMap(site -> site.mobs.stream())).filter(Spawned::counted);
    }

    synchronized void update() {
        if (closed) return;
        manual.removeIf(spawn -> spawn.mob().isRemoved() || spawn.registration().isCompletedExceptionally());
        if (pendingLootPlacements != null && nanoTime.getAsLong() - nextLootRetry >= 0 && reloads.isDone()) {
            var pending = pendingLootPlacements;
            nextLootRetry = nanoTime.getAsLong() + LOOT_RETRY_NANOS;
            refreshPlacements(() -> pending, pending).whenComplete((ignored, failure) -> {
                if (failure != null && !closed) LOG.log(System.Logger.Level.WARNING, "戦利品待ちの配置を再読込できません", failure);
            });
        }
        if (sites.isEmpty()) return;
        Map<Instance, SpawnContext> byInstance = new IdentityHashMap<>();
        boolean anyPlayersOnline = false;

        for (var entry : sitesByInstance.entrySet()) {
            Instance instance = entry.getKey();
            var rawPlayers = instance.getPlayers();
            List<Player> eligiblePlayers;
            if (rawPlayers.isEmpty()) {
                eligiblePlayers = List.of();
            } else {
                var list = new ArrayList<Player>(rawPlayers.size());
                for (Player player : rawPlayers) {
                    if (CombatMob.available(player) && eligible.test(player)) list.add(player);
                }
                eligiblePlayers = list;
            }
            if (!eligiblePlayers.isEmpty()) anyPlayersOnline = true;
            var context = new SpawnContext(eligiblePlayers, instance.getTime(), overworld.test(instance));
            byInstance.put(instance, context);
            for (Site site : entry.getValue()) {
                if (eligiblePlayers.isEmpty() && site.mobs.isEmpty()) continue;
                site.refresh(context);
            }
        }
        if (!anyPlayersOnline) return;
        // 無人期間中にスポナー抽選の初期分散（nextAttempt）が追い越されて同期集中しないよう、在室時のみ進める。
        tick += STEP;

        Map<String, Integer> populationCounts = null;
        int budget = SPAWN_ATTEMPTS_PER_STEP;
        for (int j = 0; j < sites.size() && budget > 0; j++) {
            int index = (firstSite + j) % sites.size();
            Site site = sites.get(index);
            if (tick < site.nextAttempt) continue;
            site.nextAttempt = tick + site.placement.spawner().interval();
            var context = byInstance.get(site.placement.instance());
            if (context == null || context.players().isEmpty()) continue;
            if (!site.canSpawn(context.players())) continue;
            if (populationCounts == null && site.placement.spawner().typeLimit() > 0) {
                populationCounts = countPopulations();
            }
            if (attempt(site, populationCounts)) budget--;
            if (budget == 0) firstSite = (index + 1) % sites.size();
        }
    }

    private boolean attempt(Site site, Map<String, Integer> populationCounts) {
        var random = ThreadLocalRandom.current();
        var spawner = site.placement.spawner();
        if (random.nextDouble(100) >= spawner.chance()) return false;
        if (nearby(site) >= spawner.nearbyLimit()) return false;
        int typeLimit = spawner.typeLimit();
        var candidates = new ArrayList<MobMaster.Candidate>(site.candidates.size());
        for (MobMaster.Candidate entry : site.candidates) {
            if (entry.field().awaitingLoot()) continue;
            if (typeLimit > 0 && populationCounts.getOrDefault(entry.mob().id(), 0) >= typeLimit) continue;
            candidates.add(entry);
        }
        if (candidates.isEmpty()) return false;
        var definition = choose(candidates, random);
        Pos position = spawnPosition(site.placement, definition.mob(), random);
        if (position == null) return true;

        var spawned = register(definition, site.placement.instance(), position);
        ServerExceptions.observe("CombatMobs#attempt", spawned.registration());
        site.mobs.add(spawned);
        if (populationCounts != null) {
            populationCounts.merge(definition.mob().id(), 1, Integer::sum);
        }
        return true;
    }

    private Spawned register(MobMaster.FieldDefinition definition, Instance instance, Pos position) {
        var mob = fieldSpellStats == null ? new CombatMob(definition, position, eligible, playerDefense)
                : new CombatMob(definition, position, eligible, playerDefense, fieldSpellStats);
        if (fieldConditionStats != null) mob.fieldConditionStats(fieldConditionStats);
        var registration = mob.setInstance(instance, position);
        registration.whenComplete((unused, failure) -> {
            if (closed || failure != null) mob.remove();
        });
        return new Spawned(mob, instance, position, registration);
    }

    private void replaceSites(List<Site> updated) {
        sites = List.copyOf(updated);
        // 近傍上限は配置の Instance の同一性で判定する。Mob 本体の生死や位置は索引に含めない。
        Map<Instance, List<Site>> index = new IdentityHashMap<>();
        for (Site site : sites) {
            index.computeIfAbsent(site.placement.instance(), ignored -> new ArrayList<>()).add(site);
        }
        sitesByInstance = index;
    }

    private long nearby(Site site) {
        var spawner = site.placement.spawner();
        int limit = spawner.nearbyLimit();
        if (limit <= 0) return 0L;
        double radiusSquared = spawner.radius() * spawner.radius();
        Pos origin = site.placement.origin();
        var instance = site.placement.instance();
        long count = 0L;
        for (Spawned spawn : manual) {
            if (spawn.instance() == instance && spawn.counted()
                    && spawn.position().distanceSquared(origin) <= radiusSquared) {
                if (++count >= limit) return count;
            }
        }
        for (Site peer : sitesByInstance.getOrDefault(instance, List.of())) {
            for (Spawned spawn : peer.mobs) {
                if (spawn.counted() && spawn.position().distanceSquared(origin) <= radiusSquared) {
                    if (++count >= limit) return count;
                }
            }
        }
        return count;
    }

    private Map<String, Integer> countPopulations() {
        var counts = new HashMap<String, Integer>();
        for (Spawned spawn : manual) {
            if (spawn.counted()) counts.merge(spawn.mob().mobId(), 1, Integer::sum);
        }
        for (Site site : sites) {
            for (Spawned spawn : site.mobs) {
                if (spawn.counted()) counts.merge(spawn.mob().mobId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    private static MobMaster.FieldDefinition choose(List<MobMaster.Candidate> candidates, ThreadLocalRandom random) {
        long total = candidates.stream().mapToLong(MobMaster.Candidate::weight).sum();
        long roll = random.nextLong(total);
        for (MobMaster.Candidate candidate : candidates) {
            roll -= candidate.weight();
            if (roll < 0) return candidate.field();
        }
        throw new IllegalStateException("スポナーに抽選可能なMobがありません");
    }

    private static Pos spawnPosition(MobMaster.Placement placement, MobMaster.Definition definition, ThreadLocalRandom random) {
        var spawner = placement.spawner();
        var instance = placement.instance();
        var origin = placement.origin();
        var dimension = MinecraftServer.getDimensionTypeRegistry().get(instance.getDimensionType());
        int height = Math.max(1, (int) Math.ceil(definition.type().height()));
        int min = (int) Math.max(dimension.minY(), origin.blockY() - spawner.radius());
        int max = (int) Math.min(dimension.maxY() - height - 1, origin.blockY() + spawner.radius());
        for (int attempt = 0; attempt < SEARCH_COLUMNS; attempt++) {
            double angle = random.nextDouble(2 * Math.PI);
            double radius = Math.sqrt(random.nextDouble()) * spawner.radius();
            var column = origin.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            var chunk = instance.getChunkAt(column);
            if (chunk == null) continue;
            int x = column.blockX();
            int z = column.blockZ();
            chunk.lockReadLock();
            try {
                if (!chunk.isLoaded()) continue;
                int localX = CoordConversion.globalToSectionRelative(x);
                int localZ = CoordConversion.globalToSectionRelative(z);
                int top = Math.min(max, chunk.motionBlockingHeightmap().getHeight(localX, localZ));
                for (int y = top; y >= min; y--) {
                    Block ground = chunk.getBlock(x, y, z);
                    if (!ground.solid() || ground.fluid() || ground.key().value().endsWith("_leaves")
                            || !spawner.ground().isEmpty() && !spawner.ground().contains(ground.defaultState())) continue;
                    if (openAbove(chunk, x, y, z, height)) return new Pos(x + .5d, y + 1d, z + .5d);
                }
            } finally {
                chunk.unlockReadLock();
            }
        }
        return null;
    }

    private static boolean openAbove(Block.Getter blocks, int x, int y, int z, int height) {
        for (int offset = 1; offset <= height; offset++) {
            Block block = blocks.getBlock(x, y + offset, z);
            if (block.solid() || block.fluid()) return false;
        }
        return true;
    }

    private record Spawned(CombatMob mob, Instance initialInstance, Pos initialPosition, CompletableFuture<Void> registration) {
        Instance instance() {
            return registration.isDone() ? mob.getInstance() : initialInstance;
        }

        boolean counted() {
            return !mob.isDead() && !mob.isRemoved() && !registration.isCompletedExceptionally();
        }

        Pos position() {
            return registration.isDone() ? mob.getPosition() : initialPosition;
        }
    }

    private static final class Site {
        private MobMaster.Placement placement;
        private final List<Spawned> mobs = new ArrayList<>();
        private List<MobMaster.Candidate> candidates = List.of();
        private long nextAttempt;

        private Site(MobMaster.Placement placement) {
            this.placement = placement;
            nextAttempt = Math.floorMod(placement.id().hashCode(), placement.spawner().interval());
        }

        private void clear() {
            mobs.forEach(spawn -> spawn.mob().remove());
            mobs.clear();
        }

        private void refresh(SpawnContext context) {
            double range = placement.spawner().radius() + OUT_OF_RANGE_MARGIN;
            double rangeSquared = range * range;
            Pos origin = placement.origin();
            boolean nearby = false;
            for (Player player : context.players()) {
                if (player.getPosition().distanceSquared(origin) <= rangeSquared) {
                    nearby = true;
                    break;
                }
            }
            if (!nearby && mobs.isEmpty()) {
                candidates = List.of();
                return;
            }
            candidates = placement.spawner().candidatesAt(context.time(), context.overworld());
            if (mobs.isEmpty()) return;
            boolean playerNearby = nearby;
            mobs.removeIf(spawn -> {
                CombatMob mob = spawn.mob();
                if (mob.isRemoved() || spawn.registration().isCompletedExceptionally()) return true;
                if (mob.isDead() || !spawn.registration().isDone()) return false;
                if (mob.inCombat() && (!playerNearby || mob.getHealth() < mob.getAttributeValue(Attribute.MAX_HEALTH))) return false;
                boolean matching = false;
                for (int i = 0; i < candidates.size(); i++) {
                    var entry = candidates.get(i).mob();
                    if (entry.id().equals(mob.mobId()) && entry.level() == mob.mobLevel()) {
                        matching = true;
                        break;
                    }
                }
                if (playerNearby && matching) return false;
                mob.remove();
                return true;
            });
        }

        private boolean canSpawn(List<Player> players) {
            if (candidates.isEmpty()) return false;
            var spawner = placement.spawner();
            double radiusSquared = spawner.radius() * spawner.radius();
            Pos origin = placement.origin();
            long playerCount = 0L;
            for (Player player : players) {
                if (player.getPosition().distanceSquared(origin) <= radiusSquared && ++playerCount >= 6L) break;
            }
            long desired = Math.min(spawner.limit(), playerCount * spawner.perPlayer());
            if (desired <= 0L) return false;
            long active = 0L;
            for (Spawned spawn : mobs) {
                if (spawn.counted() && ++active >= desired) return false;
            }
            return true;
        }
    }
}
