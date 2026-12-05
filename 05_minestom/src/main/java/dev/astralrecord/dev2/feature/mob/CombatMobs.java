package dev.astralrecord.dev2.feature.mob;

import com.google.gson.JsonArray;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.world.DimensionType;

/** 起動時のスポナー配置に従って出現したMobの同時上限と寿命を管理する。 */
public final class CombatMobs implements AutoCloseable {
    private static final int STEP = 5;
    private static final int SPAWN_ATTEMPTS_PER_STEP = 2;
    private static final int SEARCH_COLUMNS = 6;
    private static final int OUT_OF_RANGE_MARGIN = 16;

    private final List<Site> sites;
    private final Predicate<Player> eligible;
    private final Function<Player, CombatDefense> playerDefense;
    private Task task;
    private volatile boolean closed;
    private long tick;
    private int firstSite;

    public CombatMobs(Worlds worlds, JsonArray placements, MasterData.Source source) throws IOException {
        this(worlds, placements, source, player -> true, player -> CombatDefense.NONE);
    }

    public CombatMobs(Worlds worlds, JsonArray placements, MasterData.Source source, Predicate<Player> eligible,
                      Function<Player, CombatDefense> playerDefense) throws IOException {
        this(MobMaster.load(placements, id -> worlds.contains(id) ? worlds.instance(id) : null, source),
                eligible, playerDefense);
    }

    CombatMobs(List<MobMaster.Placement> placements, Predicate<Player> eligible,
               Function<Player, CombatDefense> playerDefense) {
        this.sites = placements.stream().map(Site::new).toList();
        this.eligible = eligible;
        this.playerDefense = playerDefense;
    }

    public synchronized void start() {
        if (closed || task != null || sites.isEmpty()) return;
        task = MinecraftServer.getSchedulerManager().scheduleTask(this::update, TaskSchedule.nextTick(), TaskSchedule.tick(STEP));
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (task != null) task.cancel();
        for (Site site : sites) {
            for (Spawned spawn : site.mobs) spawn.mob().remove();
            site.mobs.clear();
        }
    }

    synchronized void update() {
        if (closed || sites.isEmpty()) return;
        tick += STEP;
        Map<Instance, List<Player>> playersByInstance = new HashMap<>();

        for (Site site : sites) {
            List<Player> players = playersByInstance.computeIfAbsent(site.placement.instance(), instance ->
                    instance.getPlayers().stream().filter(CombatMob::available).filter(eligible).toList());
            site.refresh(players);
        }

        int budget = SPAWN_ATTEMPTS_PER_STEP;
        for (int j = 0; j < sites.size() && budget > 0; j++) {
            int index = (firstSite + j) % sites.size();
            Site site = sites.get(index);
            if (tick < site.nextAttempt) continue;
            site.nextAttempt = tick + site.placement.spawner().interval();
            if (site.canSpawn(playersByInstance.get(site.placement.instance())) && attempt(site)) budget--;
            if (budget == 0) firstSite = (index + 1) % sites.size();
        }
    }

    private boolean attempt(Site site) {
        var random = ThreadLocalRandom.current();
        var spawner = site.placement.spawner();
        if (random.nextDouble(100) >= spawner.chance()) return false;
        if (nearby(site) >= spawner.nearbyLimit()) return false;
        var candidates = site.candidates.stream()
                .filter(entry -> spawner.typeLimit() == 0 || population(entry.mob().id()) < spawner.typeLimit())
                .toList();
        if (candidates.isEmpty()) return false;
        MobMaster.Definition definition = choose(candidates, random);
        Pos position = spawnPosition(site.placement, definition, random);
        if (position == null) return true;

        var mob = new CombatMob(definition, position, eligible, playerDefense);
        var registration = mob.setInstance(site.placement.instance(), position);
        site.mobs.add(new Spawned(mob, position, registration));
        registration.whenComplete((unused, failure) -> {
            if (closed || failure != null) mob.remove();
        });
        return true;
    }

    private long nearby(Site site) {
        double radius = site.placement.spawner().radius();
        return sites.stream().filter(value -> value.placement.instance() == site.placement.instance())
                .flatMap(value -> value.mobs.stream()).filter(Spawned::counted)
                .filter(spawn -> spawn.position().distanceSquared(site.placement.origin()) <= radius * radius)
                .limit(site.placement.spawner().nearbyLimit()).count();
    }

    private long population(String id) {
        return sites.stream().flatMap(site -> site.mobs.stream()).filter(Spawned::counted)
                .filter(spawn -> spawn.mob().mobId().equals(id)).count();
    }

    private static MobMaster.Definition choose(List<MobMaster.Candidate> candidates, ThreadLocalRandom random) {
        long total = candidates.stream().mapToLong(MobMaster.Candidate::weight).sum();
        long roll = random.nextLong(total);
        for (MobMaster.Candidate candidate : candidates) {
            roll -= candidate.weight();
            if (roll < 0) return candidate.mob();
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

    private record Spawned(CombatMob mob, Pos initialPosition, CompletableFuture<Void> registration) {
        boolean counted() {
            return !mob.isDead() && !mob.isRemoved() && !registration.isCompletedExceptionally();
        }

        Pos position() {
            return registration.isDone() ? mob.getPosition() : initialPosition;
        }
    }

    private static final class Site {
        private final MobMaster.Placement placement;
        private final List<Spawned> mobs = new ArrayList<>();
        private List<MobMaster.Candidate> candidates = List.of();
        private long nextAttempt;

        private Site(MobMaster.Placement placement) {
            this.placement = placement;
            nextAttempt = Math.floorMod(placement.id().hashCode(), placement.spawner().interval());
        }

        private void refresh(List<Player> players) {
            var instance = placement.instance();
            candidates = placement.spawner().candidatesAt(instance.getTime(), DimensionType.OVERWORLD.equals(instance.getDimensionType()));
            double range = placement.spawner().radius() + OUT_OF_RANGE_MARGIN;
            boolean nearby = players.stream().anyMatch(player -> player.getPosition().distanceSquared(placement.origin()) <= range * range);
            mobs.removeIf(spawn -> {
                CombatMob mob = spawn.mob();
                if (mob.isRemoved() || spawn.registration().isCompletedExceptionally()) return true;
                if (mob.isDead() || !spawn.registration().isDone()) return false;
                if (mob.inCombat() && (!nearby || mob.getHealth() < mob.getAttributeValue(Attribute.MAX_HEALTH))) return false;
                boolean matching = candidates.stream().anyMatch(entry ->
                        entry.mob().id().equals(mob.mobId()) && entry.mob().level() == mob.mobLevel());
                if (nearby && matching) return false;
                mob.remove();
                return true;
            });
        }

        private boolean canSpawn(List<Player> players) {
            if (candidates.isEmpty()) return false;
            var spawner = placement.spawner();
            double radius = spawner.radius();
            long playerCount = players.stream().filter(player ->
                    player.getPosition().distanceSquared(placement.origin()) <= radius * radius).limit(6).count();
            long desired = Math.min(spawner.limit(), playerCount * spawner.perPlayer());
            return desired > 0 && mobs.stream().filter(Spawned::counted).count() < desired;
        }
    }
}
