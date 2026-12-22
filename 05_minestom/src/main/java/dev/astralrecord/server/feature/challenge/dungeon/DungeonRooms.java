package dev.astralrecord.server.feature.challenge.dungeon;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonLayout.Connection;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonLayout.Point;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonLayout.Room;
import dev.astralrecord.server.feature.mob.DungeonMobProfile;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.ShapeImpl;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.generator.GenerationUnit;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.timer.TaskSchedule;

import java.util.*;
import java.util.function.BiFunction;
import java.util.random.RandomGenerator;

import static dev.astralrecord.server.feature.challenge.ChallengeMasterValues.*;

public final class DungeonRooms {
    public record Foe(String id, int level, Pos position) {}
    private record GroundDecor(Block block, boolean doubleHeight) {}
    public record GatePlane(Point center, int dx, int dz) {
        public Point at(int width, int depth) {
            return new Point(center.x() + Math.abs(dz) * width + dx * depth,
                    center.z() + Math.abs(dx) * width + dz * depth);
        }
    }

    private static final int LIGHT_SPACING = 6;
    private static final long DECORATION_SALT = 0x510E527FADE682D1L;
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private final DungeonGeneration generation;
    public final DungeonLayout layout;
    public final List<DungeonMapLayoutPlanner.Placement> placements;
    public final List<DungeonMapLayoutPlanner.CorridorPlacement> mapCorridors;
    private final Map<Point, Integer> corridors = new HashMap<>();
    private final Map<Point, Room> floors = new HashMap<>();
    private final Set<Point> corridorLights = new HashSet<>();
    private final List<GatePlane> gates = new ArrayList<>();
    private final Map<Point, Integer> gateBlockOwners;
    private final Map<Integer, Point> treasureChests = new HashMap<>();
    private final Map<Integer, Point> eliteAltars = new HashMap<>();
    private final Map<Point, Integer> restBlocks = new HashMap<>();
    private final Map<Integer, Pos> restRespawns = new HashMap<>();
    private final Map<Integer, Set<Point>> entrances = new HashMap<>();
    private final Map<Point, Integer> approaches = new HashMap<>();
    private final Map<Integer, Pos> entranceLandings = new HashMap<>();
    private final List<List<Foe>> encounters = new ArrayList<>();
    private final JsonObject theme;
    private final Palette floorPalette;
    private final Palette corridorPalette;
    private final Palette ceilingPalette;
    private final Palette wallPalette;
    private final boolean indoor;
    private final Block supportMaterial;
    private final Block beamMaterial;
    private final Map<Point, GroundDecor> groundDecorations;
    private final Map<Point, Block[]> oreWalls;
    private final Set<Point> outdoorLights;
    private final Block outdoorLight;
    private final int outdoorLightOffset;
    private final Pos clearReturnPortal;

    public DungeonRooms(JsonObject raw, long seed, BiFunction<String, Integer, DungeonMobProfile> profiles) {
        this(raw, seed, profiles, () -> {});
    }

    public DungeonRooms(JsonObject raw, long seed, BiFunction<String, Integer, DungeonMobProfile> profiles,
                 Runnable checkPreparing) {
        generation = DungeonGeneration.read(raw);
        layout = new DungeonLayoutPlanner(checkPreparing).plan(generation, seed);
        var map = new DungeonMapLayoutPlanner();
        placements = map.plan(layout);
        mapCorridors = map.planCorridors(layout, placements);
        theme = object(raw, "theme");
        floorPalette = themePalette("floor");
        corridorPalette = themePalette("corridor");
        ceilingPalette = themePalette("ceiling");
        wallPalette = themePalette("wall");
        indoor = value(theme, "landscape") == null || !"PLAINS".equalsIgnoreCase(text(theme, "landscape"));
        var decorations = object(theme, "decorations");
        supportMaterial = decorationBlock(decorations, "supportMaterial", Block.OAK_LOG);
        beamMaterial = decorationBlock(decorations, "beamMaterial", Block.OAK_PLANKS);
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
        this.gateBlockOwners = Map.copyOf(gateOwners);
        for (Room room : layout.rooms()) {
            var b = room.bounds();
            if (room.role() == DungeonLayout.RoomRole.TREASURE) {
                treasureChests.put(room.id(), new Point(b.centerX(), b.centerZ()));
            } else if (room.role() == DungeonLayout.RoomRole.ELITE) {
                eliteAltars.put(room.id(), new Point(b.centerX(), b.centerZ()));
            } else if (room.role() == DungeonLayout.RoomRole.REST) {
                int cx = b.centerX(), cz = b.centerZ();
                restBlocks.put(new Point(cx, cz), room.id());
                restBlocks.put(new Point(cx, cz - 1), room.id());
                restBlocks.put(new Point(cx + 1, cz), room.id());
                restRespawns.put(room.id(), new Pos(cx + .5, layout.baseY() + 1, cz + 1.5));
            }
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
        groundDecorations = planGroundDecor(new Palette(array(decorations, "rubble"), Block.COBBLESTONE),
                profiles, checkPreparing);
        oreWalls = indoor ? planOreWalls(new Palette(array(decorations, "accent"), Block.COAL_ORE), checkPreparing)
                : Map.of();
        var light = indoor ? Block.AIR : themeBlock("lightMaterial", Block.AIR);
        outdoorLight = light;
        // Match Paper: a collidable light replaces its support block; a passable one sits above it.
        outdoorLightOffset = light.collisionShape() instanceof ShapeImpl shape && !shape.boundingBoxes().isEmpty() ? 0 : 1;
        clearReturnPortal = planClearReturnPortal();
        outdoorLights = light.lightEmission() > 0 ? planOutdoorLights(gateOwners.keySet(), profiles, checkPreparing) : Set.of();
    }

    private Pos planClearReturnPortal() {
        int bossId = layout.bossRoomId();
        Room boss = layout.rooms().get(bossId);
        Pos center = reward();
        Pos landing = entranceLandings.get(bossId);
        int prefDx = 0;
        int prefDz = -1;
        if (landing != null) {
            double awayX = center.x() - landing.x();
            double awayZ = center.z() - landing.z();
            if (Math.abs(awayX) >= Math.abs(awayZ)) {
                prefDx = awayX >= 0 ? 1 : -1;
                prefDz = 0;
            } else {
                prefDx = 0;
                prefDz = awayZ >= 0 ? 1 : -1;
            }
        }
        int[][] candidateDirs = {
                {prefDx, prefDz},
                {-prefDz, prefDx},
                {prefDz, -prefDx},
                {-prefDx, -prefDz}
        };
        int cx = center.blockX();
        int cz = center.blockZ();
        for (int[] dir : candidateDirs) {
            for (int dist : new int[]{4, 3, 2}) {
                int x = cx + dir[0] * dist;
                int z = cz + dir[1] * dist;
                // ポータル幅（左右1マスずつ）もボス部屋の床内に収まる場所を優先する。
                int sideX = Math.abs(dir[1]);
                int sideZ = Math.abs(dir[0]);
                if (boss.interior(x, z) && boss.interior(x + sideX, z + sideZ)
                        && boss.interior(x - sideX, z - sideZ)
                        && !corridors.containsKey(new Point(x, z))) {
                    return portalFacingCenter(x, z, center);
                }
            }
        }
        for (int[] dir : candidateDirs) {
            for (int dist : new int[]{3, 2}) {
                int x = cx + dir[0] * dist;
                int z = cz + dir[1] * dist;
                if (boss.interior(x, z)) return portalFacingCenter(x, z, center);
            }
        }
        return center.add(0, 0, -2).withView(0f, 0f);
    }

    private static Pos portalFacingCenter(int x, int z, Pos center) {
        double px = x + .5;
        double pz = z + .5;
        float yaw = (float) Math.toDegrees(Math.atan2(-(center.x() - px), center.z() - pz));
        return new Pos(px, center.y(), pz, yaw, 0f);
    }

    private Set<Point> planOutdoorLights(Set<Point> closedGates,
            BiFunction<String, Integer, DungeonMobProfile> profiles, Runnable checkPreparing) {
        var excluded = new HashSet<>(closedGates);
        entrances.values().forEach(excluded::addAll);
        excluded.addAll(approaches.keySet());
        entranceLandings.values().forEach(pos -> excluded.add(new Point(pos.blockX(), pos.blockZ())));
        excluded.add(new Point(spawn().blockX(), spawn().blockZ()));
        excluded.add(new Point(reward().blockX(), reward().blockZ()));
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                excluded.add(new Point(clearReturnPortal.blockX() + dx, clearReturnPortal.blockZ() + dz));
        for (Room room : layout.rooms()) {
            checkPreparing.run();
            excluded.addAll(encounterFootprint(room, profiles));
        }

        var lights = new HashSet<Point>();
        for (Room room : layout.rooms()) {
            checkPreparing.run();
            var b = room.bounds();
            var candidates = new ArrayList<Point>();
            boolean lit = false;
            for (int x = b.minX() + 2; x <= b.maxX() - 2; x++)
                for (int z = b.minZ() + 2; z <= b.maxZ() - 2; z++) {
                    var point = new Point(x, z);
                    if (!room.interior(x, z) || excluded.contains(point) || groundDecorations.containsKey(point)
                            || !material(floorPalette, x, layout.baseY(), z).solid()) continue;
                    if (Math.floorMod(x - b.centerX(), LIGHT_SPACING) == 0
                            && Math.floorMod(z - b.centerZ(), LIGHT_SPACING) == 0) {
                        lights.add(point);
                        lit = true;
                    } else candidates.add(point);
                }
            if (!lit) candidates.stream().min(Comparator
                    .comparingInt((Point p) -> Math.abs(p.x() - b.centerX()) + Math.abs(p.z() - b.centerZ()))
                    .thenComparingInt(Point::x).thenComparingInt(Point::z)).ifPresent(lights::add);
        }

        for (Connection connection : layout.connections()) {
            checkPreparing.run();
            var line = connection.centerLine();
            boolean lit = false;
            for (int i = LIGHT_SPACING / 2; i < line.size(); i += LIGHT_SPACING)
                lit |= placeOutdoorCorridorLight(line.get(i), excluded, lights);
            if (!lit) placeOutdoorCorridorLight(line.get(line.size() / 2), excluded, lights);
        }
        return Set.copyOf(lights);
    }

    private boolean placeOutdoorCorridorLight(Point point, Set<Point> excluded, Set<Point> lights) {
        if (floors.containsKey(point) || excluded.contains(point)
                || !material(corridorPalette, point.x(), layout.baseY(), point.z()).solid()) return false;
        lights.add(point);
        return true;
    }

    private Map<Point, Block[]> planOreWalls(Palette accents, Runnable checkPreparing) {
        var result = new HashMap<Point, Block[]>();
        for (Room room : layout.rooms()) {
            if (room.type() != DungeonRoomType.ORE_CHAMBER) continue;
            checkPreparing.run();
            var random = new SplittableRandom(layout.seed() ^ (DECORATION_SALT * (room.id() + 1L)));
            var b = room.bounds();
            for (int x = b.minX(); x <= b.maxX(); x++) for (int z = b.minZ(); z <= b.maxZ(); z++) {
                if (!room.contains(x, z) || room.interior(x, z)) continue;
                var point = new Point(x, z);
                for (int h = 1; h < layout.roomHeight() - 1; h++) {
                    if (random.nextDouble() >= .14) continue;
                    Block material = accents.draw(random);
                    // 旧版同様に入口も抽選順に含めるが、通路を壁材で埋め戻さない。
                    if (!corridors.containsKey(point) && material.solid())
                        result.computeIfAbsent(point, ignored -> new Block[layout.roomHeight()])[h] = material;
                }
            }
        }
        return Map.copyOf(result);
    }

    private Map<Point, GroundDecor> planGroundDecor(Palette rubble,
            BiFunction<String, Integer, DungeonMobProfile> profiles, Runnable checkPreparing) {
        var result = new HashMap<Point, GroundDecor>();
        int clearHalfWidth = half() + 2;
        for (Room room : layout.rooms()) {
            boolean collapsed = room.type() == DungeonRoomType.COLLAPSED && room.role() != DungeonLayout.RoomRole.BOSS;
            if (indoor && !collapsed) continue;
            checkPreparing.run();
            var bounds = room.bounds();
            var spawnTiles = encounterFootprint(room, profiles);
            var random = new SplittableRandom(layout.seed() ^ (DECORATION_SALT * (room.id() + 1L)));
            if (collapsed) placeRubble(result, room, spawnTiles, rubble, random);
            if (indoor) continue;
            for (int x = bounds.minX() + 3; x <= bounds.maxX() - 3; x++) {
                for (int z = bounds.minZ() + 3; z <= bounds.maxZ() - 3; z++) {
                    if (!room.interior(x, z) || Math.abs(x - bounds.centerX()) <= clearHalfWidth
                            || Math.abs(z - bounds.centerZ()) <= clearHalfWidth) continue;
                    var point = new Point(x, z);
                    if (result.containsKey(point)) continue;
                    double roll = random.nextDouble();
                    GroundDecor decor = null;
                    if (roll < .015 && room.role() != DungeonLayout.RoomRole.BOSS) {
                        Block stone = material(wallPalette, x, layout.baseY() + 1, z);
                        boolean tall = random.nextBoolean();
                        if (stone.solid()) decor = new GroundDecor(stone, tall);
                    } else if (roll < .12 && supportsVegetation(material(floorPalette, x, layout.baseY(), z))) {
                        var flower = switch (random.nextInt(6)) {
                            case 0 -> Block.DANDELION;
                            case 1 -> Block.OXEYE_DAISY;
                            case 2 -> Block.CORNFLOWER;
                            default -> Block.SHORT_GRASS;
                        };
                        decor = new GroundDecor(flower, false);
                    }
                    if (decor != null && !corridors.containsKey(point) && !spawnTiles.contains(point))
                        result.put(point, decor);
                }
            }
        }
        return Map.copyOf(result);
    }

    private Set<Point> encounterFootprint(Room room, BiFunction<String, Integer, DungeonMobProfile> profiles) {
        var bounds = room.bounds();
        var tiles = new HashSet<Point>();
        for (Foe foe : encounters.get(room.id())) {
            int radius = Math.clamp((int) Math.ceil(profiles.apply(foe.id(), foe.level()).width() / 2),
                    1, Math.max(bounds.width(), bounds.depth()));
            for (int x = Math.max(bounds.minX(), foe.position().blockX() - radius);
                    x <= Math.min(bounds.maxX(), foe.position().blockX() + radius); x++)
                for (int z = Math.max(bounds.minZ(), foe.position().blockZ() - radius);
                        z <= Math.min(bounds.maxZ(), foe.position().blockZ() + radius); z++)
                    tiles.add(new Point(x, z));
        }
        return tiles;
    }

    private void placeRubble(Map<Point, GroundDecor> result, Room room, Set<Point> spawnTiles,
                             Palette rubble, SplittableRandom random) {
        var b = room.bounds();
        int clear = half() + 1;
        for (int x = b.minX() + 1; x < b.maxX(); x++) for (int z = b.minZ() + 1; z < b.maxZ(); z++) {
            if (!room.contains(x, z) || Math.abs(x - b.centerX()) <= clear
                    || Math.abs(z - b.centerZ()) <= clear || random.nextDouble() >= .16) continue;
            if (!room.interior(x, z)) continue;
            Block block = rubble.draw(random);
            var point = new Point(x, z);
            if (block.solid() && !corridors.containsKey(point) && !spawnTiles.contains(point))
                result.put(point, new GroundDecor(block, false));
        }
    }

    private static boolean supportsVegetation(Block floor) {
        return floor.compare(Block.GRASS_BLOCK) || floor.compare(Block.MOSS_BLOCK) || floor.compare(Block.DIRT)
                || floor.compare(Block.COARSE_DIRT) || floor.compare(Block.ROOTED_DIRT) || floor.compare(Block.PODZOL);
    }

    public Pos spawn() { return center(layout.startRoomId()); }
    public Pos reward() { return center(layout.bossRoomId()); }
    public Pos clearReturnPortal() { return clearReturnPortal; }
    public int count() { return layout.rooms().size(); }
    public List<Foe> foes(int id) { return encounters.get(id); }

    public Pos center(int id) {
        var bounds = layout.rooms().get(id).bounds();
        return new Pos(bounds.centerX() + .5, layout.baseY() + 1, bounds.centerZ() + .5);
    }

    public int roomAt(Pos pos) {
        if (pos.blockY() <= layout.baseY() || pos.blockY() >= layout.baseY() + layout.roomHeight() - 1) return -1;
        Room room = floors.get(new Point(pos.blockX(), pos.blockZ()));
        return room == null ? -1 : room.id();
    }

    public int approach(Pos pos) {
        return pos.blockY() == layout.baseY() + 1 ? approaches.getOrDefault(new Point(pos.blockX(), pos.blockZ()), -1) : -1;
    }

    public Pos entranceLanding(int room) { return entranceLandings.get(room); }

    public void generate(GenerationUnit unit) {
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
                    if (!wall) {
                        // 屋外は部屋・通路の外も連続した地面にする。攻略範囲は見えない壁で分ける。
                        if (!indoor && x >= 0 && x < layout.areaWidth() && z >= 0 && z < layout.areaDepth()) {
                            Block ground = material(floorPalette, x, y, z);
                            if (start.blockY() <= y - 1 && end.blockY() > y - 1)
                                unit.modifier().setBlock(x, y - 1, z, ground);
                            if (start.blockY() <= y && end.blockY() > y)
                                unit.modifier().setBlock(x, y, z, ground);
                        }
                        continue;
                    }
                }
                boolean corridor = room == null || (path && !room.interior(x, z));
                int corridorRoof = y + generation.corridorHeight() + 1;
                int roof = room == null ? corridorRoof : y + layout.roomHeight() - 1;
                boolean supportHall = indoor && room != null && room.type() == DungeonRoomType.SUPPORT_HALL;
                boolean pillar = supportHall && wall && Math.floorMod(x * 31 + z * 17 + room.id(), 5) == 0;
                boolean beam = supportHall && room.interior(x, z)
                        && (x == room.bounds().centerX() || z == room.bounds().centerZ());
                // ハッシュで壁の高さを固定し、チャンクを生成する順番に依存させない。
                int visibleWallHeight = !indoor && wall && room != null
                        ? 1 + new SplittableRandom(layout.seed() ^ x * 341873128712L ^ z * 132897987541L).nextInt(2)
                        : 1;
                GroundDecor groundDecor = groundDecorations.get(point);
                Block[] accents = oreWalls.get(point);
                for (int h = Math.max(start.blockY(), y - 1); h <= Math.min(end.blockY() - 1, roof); h++) {
                    Palette palette = h <= y ? (corridor && (indoor || path) ? corridorPalette : floorPalette)
                            : h == roof || corridor && h == corridorRoof ? ceilingPalette
                            : wall || corridor && h > corridorRoof ? wallPalette : null;
                    if (!indoor && (h == roof || corridor && h >= corridorRoof
                            || wall && h > y + visibleWallHeight))
                        unit.modifier().setBlock(x, h, z, Block.BARRIER);
                    else if (h == y + outdoorLightOffset && outdoorLights.contains(point))
                        unit.modifier().setBlock(x, h, z, outdoorLight);
                    else if (h == roof && corridorLights.contains(point))
                        unit.modifier().setBlock(x, h, z, Block.SEA_LANTERN);
                    else if (pillar && h > y && h < roof)
                        unit.modifier().setBlock(x, h, z, supportMaterial);
                    else if (beam && h == roof)
                        unit.modifier().setBlock(x, h, z, beamMaterial);
                    else if (accents != null && h > y && h < roof && accents[h - y] != null)
                        unit.modifier().setBlock(x, h, z, accents[h - y]);
                    else if (palette != null) unit.modifier().setBlock(x, h, z, material(palette, x, h, z));
                    else if (groundDecor != null && (h == y + 1 || h == y + 2 && groundDecor.doubleHeight()))
                        unit.modifier().setBlock(x, h, z, groundDecor.block());
                    else if (indoor && room != null && h == roof - 1 && x == room.bounds().centerX() && z == room.bounds().centerZ())
                        unit.modifier().setBlock(x, h, z, themeBlock("lightMaterial", Block.LANTERN));
                }
            }
        }
    }

    public Pos clearedDestination(InstanceContainer instance, int id) {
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

    public GatePlane gatePlane(int connection) { return gates.get(connection); }

    public Integer gateConnectionAt(net.minestom.server.coordinate.Point pos) {
        if (pos == null) return null;
        int y = pos.blockY();
        if (y <= layout.baseY() || y > layout.baseY() + generation.corridorHeight()) return null;
        return gateBlockOwners.get(new Point(pos.blockX(), pos.blockZ()));
    }

    public Integer treasureRoomAt(net.minestom.server.coordinate.Point pos) {
        if (pos == null || pos.blockY() != layout.baseY() + 1) return null;
        var p = new Point(pos.blockX(), pos.blockZ());
        for (var entry : treasureChests.entrySet()) {
            if (entry.getValue().equals(p)) return entry.getKey();
        }
        return null;
    }

    public Integer restRoomAt(net.minestom.server.coordinate.Point pos) {
        if (pos == null || pos.blockY() != layout.baseY() + 1) return null;
        return restBlocks.get(new Point(pos.blockX(), pos.blockZ()));
    }

    public Integer eliteAltarRoomAt(net.minestom.server.coordinate.Point pos) {
        if (pos == null || pos.blockY() != layout.baseY() + 1) return null;
        var p = new Point(pos.blockX(), pos.blockZ());
        for (var entry : eliteAltars.entrySet()) {
            if (entry.getValue().equals(p)) return entry.getKey();
        }
        return null;
    }

    public Pos eliteAltarPosition(int roomId) {
        var p = eliteAltars.get(roomId);
        return p == null ? null : new Pos(p.x() + .5, layout.baseY() + 1, p.z() + .5);
    }

    /** エリート部屋制圧時に部屋中央へ「祝福の祭壇」を出現させる。 */
    public void placeEliteAltar(InstanceContainer instance, int roomId) {
        var p = eliteAltars.get(roomId);
        if (p == null || instance == null) return;
        int y = layout.baseY() + 1;
        instance.setBlock(p.x(), y, p.z(), Block.ENCHANTING_TABLE);
        Pos center = new Pos(p.x() + 0.5, y + 0.8, p.z() + 0.5);
        var sound = Sound.sound(SoundEvent.BLOCK_ENCHANTMENT_TABLE_USE, Sound.Source.BLOCK, 1.0f, 0.9f);
        var burst = new ParticlePacket(Particle.ENCHANT, center, new Vec(0.6, 0.7, 0.6), 0.15f, 36);
        var glow = new ParticlePacket(Particle.END_ROD, center.add(0, 0.4, 0), new Vec(0.35, 0.4, 0.35), 0.04f, 16);
        for (var viewer : instance.getPlayers()) {
            if (viewer.getPosition().distanceSquared(center) <= 48 * 48) {
                viewer.playSound(sound, center);
                viewer.sendPacket(burst);
                viewer.sendPacket(glow);
            }
        }
    }

    public Pos restRespawnPosition(int roomId) {
        return restRespawns.getOrDefault(roomId, center(roomId));
    }

    public Pos treasureChestPosition(int roomId) {
        var p = treasureChests.get(roomId);
        return p == null ? null : new Pos(p.x() + .5, layout.baseY() + 1, p.z() + .5);
    }

    public List<Integer> treasureRoomIds() {
        return List.copyOf(treasureChests.keySet());
    }

    public List<Pos> specialInteractPositions() {
        List<Pos> list = new ArrayList<>();
        int y = layout.baseY() + 1;
        for (var p : treasureChests.values()) list.add(new Pos(p.x() + .5, y, p.z() + .5));
        for (var p : eliteAltars.values()) list.add(new Pos(p.x() + .5, y, p.z() + .5));
        for (var p : restBlocks.keySet()) list.add(new Pos(p.x() + .5, y, p.z() + .5));
        return list;
    }

    public void placeSpecialRoomFurnishings(InstanceContainer instance) {
        int y = layout.baseY() + 1;
        for (var room : layout.rooms()) {
            var b = room.bounds();
            int cx = b.centerX(), cz = b.centerZ();
            if (room.role() == DungeonLayout.RoomRole.TREASURE) {
                String facing = chestFacingTowardEntrance(room.id(), cx, cz);
                instance.setBlock(cx, y, cz, Block.CHEST.withProperty("facing", facing));
            } else if (room.role() == DungeonLayout.RoomRole.REST) {
                instance.setBlock(cx, y, cz, Block.RED_BED.withProperty("part", "foot").withProperty("facing", "north"));
                instance.setBlock(cx, y, cz - 1, Block.RED_BED.withProperty("part", "head").withProperty("facing", "north"));
                instance.setBlock(cx + 1, y, cz, Block.CAMPFIRE.withProperty("lit", "true"));
                if (room.interior(cx - 1, cz - 1)) instance.setBlock(cx - 1, y, cz - 1, Block.LANTERN);
                if (room.interior(cx - 1, cz)) instance.setBlock(cx - 1, y, cz, Block.BOOKSHELF);
            }
        }
    }

    private String chestFacingTowardEntrance(int roomId, int cx, int cz) {
        Pos landing = entranceLandings.get(roomId);
        if (landing == null) return "south";
        double dx = landing.x() - (cx + 0.5);
        double dz = landing.z() - (cz + 0.5);
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0 ? "east" : "west";
        }
        return dz >= 0 ? "south" : "north";
    }

    public void gate(InstanceContainer instance, int connection, boolean open) {
        var plane = gatePlane(connection);
        var edge = layout.connections().get(connection);
        var toRole = layout.rooms().get(edge.toRoomId()).role();
        var fragments = new ArrayList<ParticlePacket>();
        for (int w = -half(); w <= half(); w++) {
            var visible = plane.at(w, 0);
            if (open) {
                for (int h = 1; h <= generation.corridorHeight(); h++) {
                    var center = new Pos(visible.x() + .5, layout.baseY() + h + .5, visible.z() + .5);
                    var block = instance.getBlock(center);
                    if (!block.air() && !block.compare(Block.BARRIER))
                        fragments.add(new ParticlePacket(Particle.BLOCK.withBlock(block), center,
                                new Vec(.32, .42, .32), .04f, 18));
                }
            }
            Block closedMaterial = closedGateMaterial(toRole, w == 0);
            fill(instance, visible, open ? Block.AIR : closedMaterial);
            fill(instance, plane.at(w, 1), open ? Block.AIR : Block.BARRIER);
        }
        if (!fragments.isEmpty()) {
            var center = new Pos(plane.center().x() + .5, layout.baseY() + 1.5, plane.center().z() + .5);
            var sound = Sound.sound(SoundEvent.BLOCK_IRON_BREAK, Sound.Source.BLOCK, .9f, 1f);
            for (var viewer : instance.getPlayers()) {
                var position = viewer.getPosition();
                for (var fragment : fragments) {
                    if (position.distanceSquared(fragment.x(), fragment.y(), fragment.z()) <= 64 * 64)
                        viewer.sendPacket(fragment);
                }
                if (position.distanceSquared(center) <= 16 * 16) viewer.playSound(sound, center);
            }
        }
    }

    private Block closedGateMaterial(DungeonLayout.RoomRole toRole, boolean centerColumn) {
        return switch (toRole) {
            case TREASURE -> themeBlock("gateMaterial", Block.IRON_BARS);
            case ELITE -> centerColumn ? Block.RED_NETHER_BRICKS : Block.NETHER_BRICK_FENCE;
            default -> themeBlock("gateMaterial", Block.IRON_BARS);
        };
    }

    /** 施錠ゲートの前面（親部屋側）へ案内テキストを配置する座標と向きを返す。 */
    public Pos gateDisplayPosition(int connection) {
        var plane = gatePlane(connection);
        var edge = layout.connections().get(connection);
        var toRole = layout.rooms().get(edge.toRoomId()).role();
        double offset = Math.max(
                gateFrontOffset(closedGateMaterial(toRole, true)),
                gateFrontOffset(closedGateMaterial(toRole, false)));
        double y = layout.baseY() + Math.min(2.2, Math.max(1.4, generation.corridorHeight() - 0.8));
        double x = plane.center().x() + 0.5 - plane.dx() * offset;
        double z = plane.center().z() + 0.5 - plane.dz() * offset;
        float yaw = (float) Math.toDegrees(Math.atan2(plane.dx(), -plane.dz()));
        return new Pos(x, y, z, yaw, 0f);
    }

    private static double gateFrontOffset(Block block) {
        if (block.compare(Block.IRON_BARS) || block.name().endsWith("_pane")) return 0.22;
        if (block.name().endsWith("_fence") || block.name().endsWith("_wall")) return 0.30;
        return 0.64;
    }

    /** 施錠ゲートの開錠アニメーション（下段から順に開き、パーティクルと効果音を再生する）。 */
    public void animateGateOpen(InstanceContainer instance, int connection, Runnable onComplete) {
        var plane = gatePlane(connection);
        var center = new Pos(plane.center().x() + .5, layout.baseY() + 1.5, plane.center().z() + .5);
        var edge = layout.connections().get(connection);
        var toRole = layout.rooms().get(edge.toRoomId()).role();
        var unlockSound = Sound.sound(SoundEvent.BLOCK_IRON_DOOR_OPEN, Sound.Source.BLOCK, 1f, 1.1f);
        var keyParticle = toRole == DungeonLayout.RoomRole.TREASURE ? Particle.HAPPY_VILLAGER : Particle.FLAME;
        for (var viewer : instance.getPlayers()) {
            if (viewer.getPosition().distanceSquared(center) <= 32 * 32) {
                viewer.playSound(unlockSound, center);
                viewer.sendPacket(new ParticlePacket(keyParticle, center.add(0, .5, 0), new Vec(.5, .7, .5), .05f, 24));
            }
        }
        int totalHeight = generation.corridorHeight();
        int[] step = {1};
        MinecraftServer.getSchedulerManager().submitTask(() -> {
            if (instance.getPlayers().isEmpty() && step[0] > totalHeight) {
                return TaskSchedule.stop();
            }
            int h = step[0]++;
            if (h <= totalHeight) {
                for (int w = -half(); w <= half(); w++) {
                    Point vis = plane.at(w, 0);
                    Point bar = plane.at(w, 1);
                    Pos pos = new Pos(vis.x() + .5, layout.baseY() + h + .5, vis.z() + .5);
                    Block old = instance.getBlock(vis.x(), layout.baseY() + h, vis.z());
                    instance.setBlock(vis.x(), layout.baseY() + h, vis.z(), Block.AIR);
                    instance.setBlock(bar.x(), layout.baseY() + h, bar.z(), Block.AIR);
                    if (!old.air() && !old.compare(Block.BARRIER)) {
                        var pkt = new ParticlePacket(Particle.BLOCK.withBlock(old), pos, new Vec(.3, .3, .3), .05f, 14);
                        var spark = new ParticlePacket(Particle.ENCHANT, pos, new Vec(.35, .35, .35), .1f, 8);
                        for (var viewer : instance.getPlayers()) {
                            if (viewer.getPosition().distanceSquared(pos) <= 48 * 48) {
                                viewer.sendPacket(pkt);
                                viewer.sendPacket(spark);
                            }
                        }
                    }
                }
                var stepSound = Sound.sound(SoundEvent.BLOCK_PISTON_EXTEND, Sound.Source.BLOCK, .7f, .9f + h * .1f);
                for (var viewer : instance.getPlayers()) {
                    if (viewer.getPosition().distanceSquared(center) <= 24 * 24) viewer.playSound(stepSound, center);
                }
                return TaskSchedule.tick(4);
            }
            if (onComplete != null) onComplete.run();
            return TaskSchedule.stop();
        });
    }

    public void entrance(InstanceContainer instance, int room, boolean open) {
        for (var point : entrances.get(room)) fill(instance, point, open ? Block.AIR : Block.GLASS);
    }

    private void fill(InstanceContainer instance, Point p, Block material) {
        for (int h = 1; h <= generation.corridorHeight(); h++)
            instance.setBlock(p.x(), layout.baseY() + h, p.z(), material);
    }

    public Set<Pos> gateChunks() {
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

    /** テーマの素材表。読めない値は従来どおり、その表から素材を引いたときに例外にする。 */
    private Palette themePalette(String key) {
        Block fallback = key.equals("corridor") ? Block.COBBLESTONE : Block.STONE_BRICKS;
        try {
            return new Palette(array(theme, key), fallback);
        } catch (RuntimeException failure) {
            return new Palette(failure, fallback);
        }
    }

    /** 座標ごとに固定した種で素材を引く。結果は {@code new Random(種).nextInt(合計)} で引いた場合と同じ。 */
    private Block material(Palette palette, int x, int h, int z) {
        if (palette.empty()) return palette.fallback;
        return palette.pick(SeededRoll.nextInt(layout.seed() ^ (x * 341873128712L) ^ (z * 132897987541L) ^ h,
                palette.total()));
    }

    /**
     * 重み付きの素材表。ブロックごとに引くため、JSON の解釈とブロック名の解決を構築時に一度だけ行う。
     * 抽選の手順・乱数の消費・不正な値で例外になる時点は、行を毎回読み直していた従来の処理と同じにする。
     */
    private static final class Palette {
        public final Block fallback;
        private final RuntimeException unreadable;
        private final int size;
        private final int[] weights;
        /** 解決済みの {@link Block}、または素材名が読めなかったときの例外。 */
        private final Object[] materials;
        private final RuntimeException invalidWeights;
        private final int total;

        public Palette(JsonArray rows, Block fallback) {
            this.fallback = fallback;
            unreadable = null;
            size = rows.size();
            weights = new int[size];
            materials = new Object[size];
            RuntimeException invalid = null;
            int sum = 0;
            try {
                for (int i = 0; i < size; i++) {
                    var entry = rows.get(i).getAsJsonObject();
                    weights[i] = DungeonGeneration.weight(entry);
                    sum = Math.addExact(sum, weights[i]);
                    try {
                        materials[i] = block(text(entry, "material"), fallback);
                    } catch (RuntimeException failure) {
                        materials[i] = failure;
                    }
                }
            } catch (RuntimeException failure) {
                invalid = failure;
            }
            invalidWeights = invalid;
            total = sum;
        }

        public Palette(RuntimeException unreadable, Block fallback) {
            this.fallback = fallback;
            this.unreadable = unreadable;
            size = 0;
            weights = new int[0];
            materials = new Object[0];
            invalidWeights = null;
            total = 0;
        }

        public boolean empty() {
            if (unreadable != null) throw unreadable;
            return size == 0;
        }

        public int total() {
            if (invalidWeights != null) throw invalidWeights;
            return total;
        }

        /** 共有の乱数から引く。空の表でも抽選を一回消費する。 */
        public Block draw(RandomGenerator random) {
            if (empty()) {
                random.nextInt(1);
                return fallback;
            }
            return pick(random.nextInt(total()));
        }

        public Block pick(int roll) {
            for (int i = 0; i < size; i++) {
                if ((roll -= weights[i]) < 0) {
                    if (materials[i] instanceof RuntimeException failure) throw failure;
                    return (Block) materials[i];
                }
            }
            throw new IllegalStateException();
        }
    }

    /** {@link Random#Random(long)} の直後に {@link Random#nextInt(int)} を一回呼んだ結果を、割り当てなしで求める。 */
    private static final class SeededRoll {
        private static final long MULTIPLIER = 0x5DEECE66DL;
        private static final long ADDEND = 0xBL;
        private static final long MASK = (1L << 48) - 1;

        private SeededRoll() {}

        public static int nextInt(long seed, int bound) {
            if (bound <= 0) throw new IllegalArgumentException("bound must be positive");
            long state = (seed ^ MULTIPLIER) & MASK;
            state = (state * MULTIPLIER + ADDEND) & MASK;
            int r = (int) (state >>> 17);
            int m = bound - 1;
            if ((bound & m) == 0) return (int) ((bound * (long) r) >> 31);
            for (int u = r; u - (r = u % bound) + m < 0; ) {
                state = (state * MULTIPLIER + ADDEND) & MASK;
                u = (int) (state >>> 17);
            }
            return r;
        }
    }

    private static Block decorationBlock(JsonObject decorations, String key, Block fallback) {
        Block configured = value(decorations, key) == null ? fallback : block(text(decorations, key), fallback);
        return configured.solid() ? configured : fallback;
    }

    private static Block block(String name, Block fallback) {
        Block found = Block.fromKey(name.toLowerCase(Locale.ROOT));
        return found == null ? fallback : found;
    }
}
