package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.challenge.DungeonLayout.Connection;
import dev.astralrecord.dev2.feature.challenge.DungeonLayout.Point;
import dev.astralrecord.dev2.feature.challenge.DungeonLayout.Room;
import dev.astralrecord.dev2.feature.mob.DungeonMobProfile;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.generator.GenerationUnit;

import java.util.*;
import java.util.function.BiFunction;

import static dev.astralrecord.dev2.feature.challenge.ChallengeMasterValues.*;

final class DungeonRooms {
    record Foe(String id, int level, Pos position) {}
    record GatePlane(Point center, int dx, int dz) {
        Point at(int width, int depth) {
            return new Point(center.x() + Math.abs(dz) * width + dx * depth,
                    center.z() + Math.abs(dx) * width + dz * depth);
        }
    }

    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private final DungeonGeneration generation;
    final DungeonLayout layout;
    final List<DungeonMapLayoutPlanner.Placement> placements;
    final List<DungeonMapLayoutPlanner.CorridorPlacement> mapCorridors;
    private final Map<Point, Integer> corridors = new HashMap<>();
    private final Map<Point, Room> floors = new HashMap<>();
    private final Set<Point> corridorLights = new HashSet<>();
    private final List<GatePlane> gates = new ArrayList<>();
    private final Map<Integer, Set<Point>> entrances = new HashMap<>();
    private final Map<Point, Integer> approaches = new HashMap<>();
    private final Map<Integer, Pos> entranceLandings = new HashMap<>();
    private final List<List<Foe>> encounters = new ArrayList<>();
    private final JsonObject theme;

    DungeonRooms(JsonObject raw, long seed, BiFunction<String, Integer, DungeonMobProfile> profiles) {
        this(raw, seed, profiles, () -> {});
    }

    DungeonRooms(JsonObject raw, long seed, BiFunction<String, Integer, DungeonMobProfile> profiles,
                 Runnable checkPreparing) {
        generation = DungeonGeneration.read(raw);
        layout = new DungeonLayoutPlanner(checkPreparing).plan(generation, seed);
        var map = new DungeonMapLayoutPlanner();
        placements = map.plan(layout);
        mapCorridors = map.planCorridors(layout, placements);
        theme = object(raw, "theme");
        var encounter = new DungeonEncounterPlanner(object(raw, "encounter"), profiles);
        for (Room room : layout.rooms()) {
            checkPreparing.run();
            var b = room.bounds();
            for (int x = b.minX(); x <= b.maxX(); x++)
                for (int z = b.minZ(); z <= b.maxZ(); z++)
                    if (room.contains(x, z)) floors.put(new Point(x, z), room);
            encounters.add(encounter.plan(layout, room));
        }
        for (var edge : layout.connections()) {
            for (Point point : edge.centerLine()) {
                for (int dx = -half(); dx <= half(); dx++)
                    for (int dz = -half(); dz <= half(); dz++)
                        corridors.merge(new Point(point.x() + dx, point.z() + dz), edge.id(),
                                (previous, current) -> previous.equals(current) ? previous : -1);
            }
        }
        Map<Point, Integer> gateOwners = new HashMap<>();
        for (var edge : layout.connections()) {
            var plane = findGate(edge);
            gates.add(plane);
            var line = edge.centerLine();
            for (int i = 3; i < line.size(); i += 6)
                if (!floors.containsKey(line.get(i))) corridorLights.add(line.get(i));
            for (int width = -half(); width <= half(); width++)
                for (int depth = 0; depth <= 1; depth++) gateOwners.put(plane.at(width, depth), edge.id());
        }
        for (var edge : layout.connections()) {
            Room child = layout.rooms().get(edge.toRoomId());
            checkPreparing.run();
            Set<Point> entrance = new HashSet<>();
            List<Point> roomSide = new ArrayList<>();
            for (Point point : corridors.keySet()) {
                if (floors.containsKey(point) || gateOwners.getOrDefault(point, edge.id()) != edge.id()) continue;
                for (int[] dir : DIRECTIONS) {
                    var neighbor = new Point(point.x() + dir[0], point.z() + dir[1]);
                    if (child.contains(neighbor.x(), neighbor.z()) && corridors.containsKey(neighbor)) {
                        entrance.add(point);
                        roomSide.add(neighbor);
                    }
                }
            }
            var entryPoint = edge.centerLine().stream().filter(p -> child.contains(p.x(), p.z())).findFirst().orElseThrow();
            var landing = roomSide.stream().min(Comparator.comparingInt((Point p) ->
                            Math.abs(p.x() - entryPoint.x()) + Math.abs(p.z() - entryPoint.z()))
                    .thenComparingInt(Point::x).thenComparingInt(Point::z)).orElseThrow();
            entranceLandings.put(child.id(), new Pos(landing.x() + .5, layout.baseY() + 1, landing.z() + .5));
            entrances.put(child.id(), entrance);
            for (Point point : entrance) {
                for (int[] dir : DIRECTIONS) {
                    Point adjacent = new Point(point.x() + dir[0], point.z() + dir[1]);
                    if (corridors.containsKey(adjacent) && !entrance.contains(adjacent)
                            && !floors.containsKey(adjacent)) approaches.put(adjacent, child.id());
                }
            }
        }
    }

    Pos spawn() { return center(layout.startRoomId()); }
    Pos reward() { return center(layout.bossRoomId()); }
    int count() { return layout.rooms().size(); }
    List<Foe> foes(int id) { return encounters.get(id); }

    Pos center(int id) {
        var bounds = layout.rooms().get(id).bounds();
        return new Pos(bounds.centerX() + .5, layout.baseY() + 1, bounds.centerZ() + .5);
    }

    int roomAt(Pos pos) {
        if (pos.blockY() <= layout.baseY() || pos.blockY() >= layout.baseY() + layout.roomHeight() - 1) return -1;
        Room room = floors.get(new Point(pos.blockX(), pos.blockZ()));
        return room == null ? -1 : room.id();
    }

    int approach(Pos pos) {
        return pos.blockY() == layout.baseY() + 1 ? approaches.getOrDefault(new Point(pos.blockX(), pos.blockZ()), -1) : -1;
    }

    Pos entranceLanding(int room) { return entranceLandings.get(room); }

    void generate(GenerationUnit unit) {
        int y = layout.baseY();
        var start = unit.absoluteStart();
        var end = unit.absoluteEnd();
        if (end.blockY() <= y - 1 || start.blockY() >= y + layout.roomHeight()) return;
        for (int x = start.blockX(); x < end.blockX(); x++) {
            for (int z = start.blockZ(); z < end.blockZ(); z++) {
                var point = new Point(x, z);
                Room room = floors.get(point);
                boolean path = corridors.containsKey(point);
                boolean wall = room != null && !room.interior(x, z) && !path;
                if (room == null && !path) {
                    for (int[] dir : DIRECTIONS)
                        if (corridors.containsKey(new Point(x + dir[0], z + dir[1]))) wall = true;
                    if (!wall) continue;
                }
                boolean corridor = room == null || (path && !room.interior(x, z));
                int corridorRoof = y + generation.corridorHeight() + 1;
                int roof = room == null ? corridorRoof : y + layout.roomHeight() - 1;
                for (int h = Math.max(start.blockY(), y - 1); h <= Math.min(end.blockY() - 1, roof); h++) {
                    String palette = h <= y ? (corridor ? "corridor" : "floor")
                            : h == roof || corridor && h == corridorRoof ? "ceiling"
                            : wall || corridor && h > corridorRoof ? "wall" : null;
                    if (h == roof && corridorLights.contains(point))
                        unit.modifier().setBlock(x, h, z, Block.SEA_LANTERN);
                    else if (palette != null) unit.modifier().setBlock(x, h, z, material(palette, x, h, z));
                    else if (room != null && h == roof - 1 && x == room.bounds().centerX() && z == room.bounds().centerZ())
                        unit.modifier().setBlock(x, h, z, themeBlock("lightMaterial", Block.LANTERN));
                }
            }
        }
    }

    Pos clearedDestination(InstanceContainer instance, int id) {
        Pos center = center(id);
        // 報酬チェストなどで中央が埋まったときも、床のある室内の空きマスを選ぶ。
        var bounds = layout.rooms().get(id).bounds();
        Pos best = null;
        int nearest = Integer.MAX_VALUE;
        for (int x = bounds.minX() + 1; x < bounds.maxX(); x++) {
            for (int z = bounds.minZ() + 1; z < bounds.maxZ(); z++) {
                int distance = Math.abs(x - center.blockX()) + Math.abs(z - center.blockZ());
                if (distance >= nearest || !layout.rooms().get(id).interior(x, z)) continue;
                Pos point = new Pos(x + .5, center.y(), z + .5);
                if (instance.isChunkLoaded(point) && instance.getBlock(point).air()
                        && instance.getBlock(point.add(0, 1, 0)).air() && instance.getBlock(point.sub(0, 1, 0)).solid()) {
                    best = point;
                    nearest = distance;
                    if (distance == 0) return point;
                }
            }
        }
        return best;
    }

    private int half() { return generation.corridorWidth() / 2; }

    private GatePlane findGate(Connection edge) {
        var parent = layout.rooms().get(edge.fromRoomId());
        var line = edge.centerLine();
        for (int i = 1; i < line.size(); i++) {
            Point point = line.get(i), previous = line.get(i - 1);
            if (parent.contains(point.x(), point.z())) continue;
            var plane = new GatePlane(point, point.x() - previous.x(), point.z() - previous.z());
            boolean isolated = true;
            for (int depth = 0; depth <= 1 && isolated; depth++)
                for (int w = -half(); w <= half(); w++) {
                    Point cell = plane.at(w, depth);
                    if (floors.containsKey(cell) || corridors.getOrDefault(cell, -1) != edge.id()) isolated = false;
                }
            if (isolated) return plane;
        }
        throw new IllegalArgumentException("独立した通路ゲートを配置できません: " + edge.id());
    }

    GatePlane gatePlane(int connection) { return gates.get(connection); }

    void gate(InstanceContainer instance, int connection, boolean open) {
        var plane = gatePlane(connection);
        for (int w = -half(); w <= half(); w++) {
            fill(instance, plane.at(w, 0), open ? Block.AIR : themeBlock("gateMaterial", Block.IRON_BARS));
            fill(instance, plane.at(w, 1), open ? Block.AIR : Block.BARRIER);
        }
    }

    void entrance(InstanceContainer instance, int room, boolean open) {
        for (var point : entrances.get(room)) fill(instance, point, open ? Block.AIR : Block.GLASS);
    }

    private void fill(InstanceContainer instance, Point p, Block material) {
        for (int h = 1; h <= generation.corridorHeight(); h++)
            instance.setBlock(p.x(), layout.baseY() + h, p.z(), material);
    }

    Set<Pos> gateChunks() {
        Set<Pos> chunks = new HashSet<>();
        for (var plane : gates)
            for (int depth = 0; depth <= 1; depth++)
                for (int width = -half(); width <= half(); width++) addChunk(chunks, plane.at(width, depth));
        entrances.values().forEach(points -> points.forEach(point -> addChunk(chunks, point)));
        return chunks;
    }

    private void addChunk(Set<Pos> chunks, Point point) {
        chunks.add(new Pos(point.x() & ~15, layout.baseY(), point.z() & ~15));
    }

    private Block themeBlock(String key, Block fallback) {
        return value(theme, key) == null ? fallback : block(text(theme, key), fallback);
    }

    private Block material(String key, int x, int h, int z) {
        JsonArray palette = array(theme, key);
        Block fallback = key.equals("corridor") ? Block.COBBLESTONE : Block.STONE_BRICKS;
        if (palette.isEmpty()) return fallback;
        var random = new Random(layout.seed() ^ (x * 341873128712L) ^ (z * 132897987541L) ^ h);
        int total = 0;
        for (var row : palette) total += DungeonGeneration.weight(row.getAsJsonObject());
        int roll = random.nextInt(total);
        for (var row : palette) {
            var entry = row.getAsJsonObject();
            if ((roll -= DungeonGeneration.weight(entry)) < 0) return block(text(entry, "material"), fallback);
        }
        throw new IllegalStateException();
    }

    private static Block block(String name, Block fallback) {
        Block found = Block.fromKey(name.toLowerCase(Locale.ROOT));
        return found == null ? fallback : found;
    }
}
