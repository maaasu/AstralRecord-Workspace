package dev.astralrecord.server.feature.challenge.dungeon;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.mob.DungeonMobProfile;
import java.util.*;
import java.util.function.BiFunction;
import net.minestom.server.coordinate.Pos;

import static dev.astralrecord.server.feature.challenge.ChallengeMasterValues.*;

public final class DungeonEncounterPlanner {
    private record Mob(String id, DungeonMobProfile profile, int weight) {}
    private record Spawn(Mob mob, Pos point) {}

    private final List<Mob> pool = new ArrayList<>();
    private final List<Mob> elitePool = new ArrayList<>();
    private final Mob boss;
    private final DungeonGeneration.IntRange count;
    private final DungeonGeneration.IntRange eliteCount;
    private final int firstLevel;
    private final boolean variety;

    public DungeonEncounterPlanner(JsonObject encounter, BiFunction<String, Integer, DungeonMobProfile> profiles) {
        for (var entry : array(encounter, "normalMobPool")) {
            var row = entry.getAsJsonObject();
            String id = ref(row.get("mobId"), "mob");
            pool.add(new Mob(id, profiles.apply(id, integer(row, "level", 0)), DungeonGeneration.weight(row)));
        }
        for (var entry : array(encounter, "eliteMobPool")) {
            var row = entry.getAsJsonObject();
            String id = ref(row.get("mobId"), "mob");
            elitePool.add(new Mob(id, profiles.apply(id, integer(row, "level", 0)), DungeonGeneration.weight(row)));
        }
        String id = ref(encounter.get("bossMobId"), "mob");
        boss = new Mob(id, profiles.apply(id, integer(encounter, "bossMobLevel", 0)), 1);
        count = DungeonGeneration.IntRange.read(encounter, "mobsPerRoom", 2, 4);
        count.require(1, 16, "mobsPerRoom");
        eliteCount = DungeonGeneration.IntRange.read(encounter, "elitesPerRoom", 1, 2);
        eliteCount.require(1, 8, "elitesPerRoom");
        firstLevel = integer(encounter, "firstCombatRoomMaxMobLevel", 10);
        variety = value(encounter, "ensureMobVariety") != null && encounter.get("ensureMobVariety").getAsBoolean();
    }

    public List<DungeonRooms.Foe> plan(DungeonLayout layout, DungeonLayout.Room room) {
        if (room.role() == DungeonLayout.RoomRole.START
                || room.role() == DungeonLayout.RoomRole.REST
                || room.role() == DungeonLayout.RoomRole.TREASURE) return List.of();
        long seed = layout.seed() ^ (0xA54FF53A5F1D36F1L * (room.id() + 1L));
        var positions = new SplittableRandom(seed);
        var b = room.bounds();
        int y = layout.baseY() + 1;
        if (room.role() == DungeonLayout.RoomRole.BOSS)
            return List.of(new DungeonRooms.Foe(boss.id(), boss.profile().level(),
                    new Pos(b.centerX() + .5, y, b.centerZ() + .5, (float) positions.nextDouble(360), 0)));

        boolean eliteRoom = room.role() == DungeonLayout.RoomRole.ELITE;
        List<Mob> sourcePool = eliteRoom && !elitePool.isEmpty() ? elitePool : pool;
        List<Mob> eligible = !eliteRoom && room.distanceFromStart() == 1
                ? sourcePool.stream().filter(mob -> mob.profile().level() <= firstLevel).toList() : sourcePool;
        if (eligible.isEmpty()) throw new IllegalArgumentException("部屋の抽選対象 Mob がありません: " + room.id());
        var random = new SplittableRandom(seed);
        var range = eliteRoom ? eliteCount : count;
        int size = range.min() + random.nextInt(range.max() - range.min() + 1);
        List<Mob> selected = new ArrayList<>();
        if (variety && !eliteRoom) {
            Set<String> ids = new HashSet<>();
            for (var mob : eligible) if (ids.add(mob.id())) selected.add(mob);
            if (selected.size() > size) throw new IllegalArgumentException("部屋の Mob 数が種類数より少なくなっています");
        }
        int weight = eligible.stream().mapToInt(Mob::weight).sum();
        while (selected.size() < size) {
            int roll = random.nextInt(weight);
            for (var mob : eligible) {
                if ((roll -= mob.weight()) < 0) {
                    selected.add(mob);
                    break;
                }
            }
        }

        List<Pos> candidates = new ArrayList<>();
        for (int x = b.minX() + 2; x <= b.maxX() - 2; x++)
            for (int z = b.minZ() + 2; z <= b.maxZ() - 2; z++)
                if (room.interior(x, z)) candidates.add(new Pos(x + .5, y, z + .5));
        candidates.sort(Comparator.comparingInt(point ->
                Math.abs(point.blockX() - b.centerX()) + Math.abs(point.blockZ() - b.centerZ())));
        Collections.shuffle(candidates, positions.split());
        List<Spawn> placed = new ArrayList<>();
        for (Mob mob : selected) {
            float yaw = (float) positions.nextDouble(360);
            Pos point = choosePosition(candidates, placed, mob.profile(), room, layout.roomHeight());
            if (point != null) placed.add(new Spawn(mob, point.withYaw(yaw)));
        }
        return placed.stream().map(spawn -> new DungeonRooms.Foe(
                spawn.mob().id(), spawn.mob().profile().level(), spawn.point())).toList();
    }

    private static Pos choosePosition(List<Pos> candidates, List<Spawn> placed, DungeonMobProfile profile,
                                      DungeonLayout.Room room, int height) {
        Pos best = null;
        int fewest = Integer.MAX_VALUE, fewestSame = Integer.MAX_VALUE;
        double half = profile.width() / 2;
        for (Pos point : candidates) {
            int minX = (int) Math.floor(point.x() - half), maxX = (int) Math.floor(Math.nextDown(point.x() + half));
            int minZ = (int) Math.floor(point.z() - half), maxZ = (int) Math.floor(Math.nextDown(point.z() + half));
            if (!room.interior(minX, minZ) || !room.interior(maxX, maxZ)
                    || !room.interior(minX, maxZ) || !room.interior(maxX, minZ)) continue;
            var bounds = room.bounds();
            boolean underLight = minX <= bounds.centerX() && maxX >= bounds.centerX()
                    && minZ <= bounds.centerZ() && maxZ >= bounds.centerZ();
            if (profile.height() > height - (underLight ? 3 : 2)) continue;
            int overlaps = 0, same = 0;
            for (Spawn other : placed) {
                double separation = half + other.mob().profile().width() / 2;
                if (Math.abs(point.x() - other.point().x()) < separation
                        && Math.abs(point.z() - other.point().z()) < separation) overlaps++;
                if (point.samePoint(other.point())) same++;
            }
            if (overlaps == 0) return point;
            if (overlaps < fewest || overlaps == fewest && same < fewestSame) {
                best = point;
                fewest = overlaps;
                fewestSame = same;
            }
        }
        return best;
    }
}
