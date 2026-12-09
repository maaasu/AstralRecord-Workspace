package dev.astralrecord.server.feature.mob;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Instance;

/** 公開済みスポナーから作る、同一ワールドの地域と実効レベルの読み取り専用索引。 */
final class MobRegions {
    static final MobRegions EMPTY = new MobRegions(Map.of());
    private static final double INDEXED_RADIUS = 64;
    record Site(String id, Pos origin, double radiusSquared, String region, long levelSum, long weight) {}
    record Value(String name, int level) {}
    private record Chunk(int x, int z) {}
    private record World(Map<Chunk, List<Site>> chunks, List<Site> wide) {}

    private final Map<Instance, World> worlds;

    private MobRegions(Map<Instance, World> worlds) { this.worlds = worlds; }

    static MobRegions build(MobMaster.Snapshot snapshot) {
        Map<Instance, Map<Chunk, List<Site>>> groups = new HashMap<>();
        Map<Instance, List<Site>> wide = new HashMap<>();
        for (var placement : snapshot.locations()) {
            var definition = placement.spawner();
            var tool = snapshot.tools().get(placement.template());
            if (tool == null || !Double.isFinite(definition.radius())) continue;
            long levels = 0, weight = 0;
            if (definition.chance() > 0) {
                for (var candidate : definition.candidates()) {
                    levels += (long) Math.max(0, candidate.mob().level()) * candidate.weight();
                    weight += candidate.weight();
                }
            }
            double radius = definition.radius();
            var site = new Site(placement.id(), placement.origin(), radius * radius, tool.region(), levels, weight);
            var groupsForWorld = groups.computeIfAbsent(placement.instance(), ignored -> new HashMap<>());
            if (radius > INDEXED_RADIUS) {
                wide.computeIfAbsent(placement.instance(), ignored -> new ArrayList<>()).add(site);
                continue;
            }
            int left = chunk(site.origin().x() - radius), right = chunk(site.origin().x() + radius);
            int minZ = chunk(site.origin().z() - radius), maxZ = chunk(site.origin().z() + radius);
            for (int x = left; x <= right; x++) for (int z = minZ; z <= maxZ; z++)
                groupsForWorld.computeIfAbsent(new Chunk(x, z), ignored -> new ArrayList<>()).add(site);
        }
        Map<Instance, World> index = new HashMap<>();
        groups.forEach((instance, chunks) -> {
            chunks.replaceAll((chunk, sites) -> List.copyOf(sites));
            index.put(instance, new World(Map.copyOf(chunks), List.copyOf(wide.getOrDefault(instance, List.of()))));
        });
        return new MobRegions(Map.copyOf(index));
    }

    Value at(Instance instance, Pos point) {
        if (instance == null) return new Value(null, 0);
        var world = worlds.get(instance);
        if (world == null) return new Value(null, 0);
        var nearby = world.chunks().getOrDefault(new Chunk(chunk(point.x()), chunk(point.z())), List.of());
        return resolve(nearby, world.wide(), point);
    }

    static Value resolve(List<Site> indexed, List<Site> wide, Pos point) {
        Site nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        long levels = 0, weight = 0;
        for (int bucket = 0; bucket < 2; bucket++) for (var site : bucket == 0 ? indexed : wide) {
            double distance = point.distanceSquared(site.origin());
            if (distance > site.radiusSquared()) continue;
            levels += site.levelSum();
            weight += site.weight();
            if (site.region() == null || site.region().isBlank()) continue;
            if (distance < nearestDistance || distance == nearestDistance && nearest != null
                    && site.id().compareTo(nearest.id()) < 0) {
                nearest = site;
                nearestDistance = distance;
            }
        }
        return new Value(nearest == null ? null : nearest.region(),
                weight == 0 ? 0 : (int) Math.round((double) levels / weight));
    }

    private static int chunk(double coordinate) { return (int) Math.floor(coordinate / 16d); }
}
