package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.mob.DungeonMobProfile;
import java.util.HashSet;
import java.util.SplittableRandom;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public final class DungeonRoomDecorationTest {
    @Test
    public void generatedSupportHallUsesMasterMaterialsWithoutBlockingDoorways() {
        verify(false);
    }

    @Test
    public void plainsDoNotUseIndoorSupportHallDecorations() {
        verify(true);
    }

    @Test
    public void plainsGenerateContinuousGroundAndOpenLookingButContainedRooms() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var raw = DungeonLayoutPlannerTest.master();
            raw.add("theme", JsonParser.parseString("""
                    {"landscape":"PLAINS",
                     "floor":[{"material":"GRASS_BLOCK"}],
                     "wall":[{"material":"ANDESITE"}],
                     "ceiling":[{"material":"STONE"}],
                     "corridor":[{"material":"DIRT_PATH"}]}
                    """));
            var rooms = new DungeonRooms(raw, 194, DungeonMobProfile::standard);
            var world = process.instance().createInstanceContainer();
            world.setGenerator(rooms::generate);
            int y = rooms.layout.baseY();
            int roof = y + rooms.layout.roomHeight() - 1;
            var outside = new Pos(0, y, 0);
            world.loadChunk(outside).join();
            assertEquals(Block.GRASS_BLOCK, world.getBlock(outside));
            assertEquals(Block.GRASS_BLOCK, world.getBlock(outside.sub(0, 1, 0)));
            assertTrue(world.getBlock(outside.add(0, 1, 0)).air());

            for (var point : java.util.List.of(rooms.spawn(), rooms.reward())) {
                world.loadChunk(point).join();
                assertEquals(Block.GRASS_BLOCK, world.getBlock(point.sub(0, 1, 0)));
                for (int h = y + 1; h < roof; h++) assertTrue(world.getBlock(point.withY(h)).air());
                assertEquals(Block.BARRIER, world.getBlock(point.withY(roof)));
            }

            var edge = rooms.layout.connections().getFirst();
            var gatePoint = rooms.gatePlane(edge.id()).center();
            var gate = new Pos(gatePoint.x(), y + 1, gatePoint.z());
            world.loadChunk(gate).join();
            assertEquals(Block.DIRT_PATH, world.getBlock(gate.sub(0, 1, 0)));
            assertEquals(Block.BARRIER, world.getBlock(gate.withY(y + 5)));
            assertTrue(world.getBlock(gate).air());
            var plane = rooms.gatePlane(edge.id());
            for (int width = -1; width <= 1; width++) for (int depth = 0; depth <= 1; depth++) {
                var cell = plane.at(width, depth);
                world.loadChunk(new Pos(cell.x(), y + 1, cell.z())).join();
            }
            var behindGate = plane.at(0, 1);
            var barrier = new Pos(behindGate.x(), y + 1, behindGate.z());
            rooms.gate(world, edge.id(), false);
            assertEquals(Block.IRON_BARS, world.getBlock(gate));
            assertEquals(Block.BARRIER, world.getBlock(barrier));
            rooms.gate(world, edge.id(), true);
            assertTrue(world.getBlock(gate).air());
            assertTrue(world.getBlock(barrier).air());
            assertEquals(Block.BARRIER, world.getBlock(gate.withY(y + 5)));

            var landing = rooms.entranceLanding(edge.toRoomId());
            world.loadChunk(landing).join();
            for (int h = 1; h <= 4; h++) assertTrue(world.getBlock(landing.withY(y + h)).air());
            for (int h = 5; h <= roof - y; h++) assertEquals(Block.BARRIER, world.getBlock(landing.withY(y + h)));

            boolean checkedCliff = false;
            var room = rooms.layout.rooms().get(rooms.layout.startRoomId());
            var bounds = room.bounds();
            for (int x = bounds.minX(); x <= bounds.maxX(); x++) for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
                if (!room.contains(x, z) || room.interior(x, z)) continue;
                var cliff = new Pos(x, y + 1, z);
                world.loadChunk(cliff).join();
                if (world.getBlock(cliff) != Block.ANDESITE) continue;
                for (int h = 3; h <= roof - y; h++) assertEquals(Block.BARRIER, world.getBlock(cliff.withY(y + h)));
                checkedCliff = true;
            }
            assertTrue("屋外の崖を生成する", checkedCliff);
        } finally {
            process.stop();
        }
    }

    @Test
    public void outdoorConfiguredLightingDoesNotReplaceLandingOrGateTiles() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var raw = DungeonLayoutPlannerTest.master();
            raw.add("theme", JsonParser.parseString("""
                    {"landscape":"PLAINS", "lightMaterial":"LANTERN",
                     "floor":[{"material":"GRASS_BLOCK"}],
                     "corridor":[{"material":"DIRT_PATH"}]}
                    """));
            var rooms = new DungeonRooms(raw, 194, DungeonMobProfile::standard);
            var world = process.instance().createInstanceContainer();
            world.setGenerator(rooms::generate);
            int y = rooms.layout.baseY();
            for (var room : rooms.layout.rooms()) {
                var b = room.bounds();
                boolean lit = false;
                for (int x = b.minX() + 2; x <= b.maxX() - 2; x++) {
                    for (int z = b.minZ() + 2; z <= b.maxZ() - 2; z++) {
                        if (!room.interior(x, z)) continue;
                        var pos = new Pos(x, y, z);
                        world.loadChunk(pos).join();
                        lit |= world.getBlock(pos).compare(Block.LANTERN)
                                || world.getBlock(pos.add(0, 1, 0)).compare(Block.LANTERN);
                    }
                }
                assertTrue("light in room " + room.id(), lit);
                for (var foe : rooms.foes(room.id())) {
                    world.loadChunk(foe.position()).join();
                    assertFalse(world.getBlock(foe.position()).compare(Block.LANTERN));
                    assertFalse(world.getBlock(foe.position().sub(0, 1, 0)).compare(Block.LANTERN));
                }
            }
            for (var point : java.util.List.of(rooms.spawn(), rooms.reward())) {
                world.loadChunk(point).join();
                assertEquals(Block.GRASS_BLOCK, world.getBlock(point.sub(0, 1, 0)));
                assertTrue(world.getBlock(point).air());
            }
            var corridor = rooms.layout.connections().getFirst();
            var gate = rooms.gatePlane(corridor.id()).center();
            var gatePos = new Pos(gate.x(), y + 1, gate.z());
            world.loadChunk(gatePos).join();
            assertEquals(Block.DIRT_PATH, world.getBlock(gatePos.sub(0, 1, 0)));
            assertTrue(world.getBlock(gatePos).air());
            assertTrue("configured light on a corridor centerline", rooms.layout.connections().stream()
                    .flatMap(edge -> edge.centerLine().stream())
                    .filter(point -> rooms.layout.rooms().stream().noneMatch(room -> room.contains(point.x(), point.z())))
                    .anyMatch(point -> {
                        var pos = new Pos(point.x(), y, point.z());
                        world.loadChunk(pos).join();
                        return world.getBlock(pos).compare(Block.LANTERN)
                                || world.getBlock(pos.add(0, 1, 0)).compare(Block.LANTERN);
                    }));
        } finally {
            process.stop();
        }
    }

    @Test
    public void outdoorPlantsAndStandingStonesLeaveRoutesAndSpawnsOpen() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var raw = DungeonLayoutPlannerTest.master();
            raw.getAsJsonObject("generation").add("roomTypes", JsonParser.parseString("""
                    [{"type":"STANDARD"}]
                    """));
            raw.getAsJsonObject("generation").add("area",
                    JsonParser.parseString("""
                    {"width":144,"depth":144}
                    """));
            raw.getAsJsonObject("generation").add("roomSize",
                    JsonParser.parseString("""
                    {"min":15,"max":27}
                    """));
            raw.getAsJsonObject("generation").add("bossRoomSize",
                    JsonParser.parseString("""
                    {"min":29,"max":31}
                    """));
            raw.add("theme", JsonParser.parseString("""
                    {"landscape":"PLAINS",
                     "floor":[{"material":"GRASS_BLOCK"},{"material":"STONE"}],
                     "wall":[{"material":"ANDESITE"}]}
                    """));
            var rooms = new DungeonRooms(raw, 194, DungeonMobProfile::standard);
            var world = process.instance().createInstanceContainer();
            world.setGenerator(rooms::generate);
            int plants = 0, stones = 0, unsupportedFloor = 0, y = rooms.layout.baseY() + 1;
            var lanes = new HashSet<DungeonLayout.Point>();
            for (var edge : rooms.layout.connections()) for (var cell : edge.centerLine())
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    lanes.add(new DungeonLayout.Point(cell.x() + dx, cell.z() + dz));
            for (var room : rooms.layout.rooms()) {
                var b = room.bounds();
                for (int x = b.minX(); x <= b.maxX(); x++) for (int z = b.minZ(); z <= b.maxZ(); z++) {
                    if (!room.interior(x, z)) continue;
                    var cell = new Pos(x, y, z);
                    world.loadChunk(cell).join();
                    Block block = world.getBlock(cell);
                    if (Math.abs(x - b.centerX()) <= 3 || Math.abs(z - b.centerZ()) <= 3
                            || lanes.contains(new DungeonLayout.Point(x, z))) {
                        assertTrue(block.air());
                        continue;
                    }
                    if (block.compare(Block.ANDESITE)) {
                        assertNotEquals(DungeonLayout.RoomRole.BOSS, room.role());
                        stones++;
                    } else if (!block.air()) {
                        assertTrue(block.compare(Block.DANDELION) || block.compare(Block.OXEYE_DAISY)
                                || block.compare(Block.CORNFLOWER) || block.compare(Block.SHORT_GRASS));
                        assertEquals(Block.GRASS_BLOCK, world.getBlock(cell.sub(0, 1, 0)));
                        plants++;
                    } else if (world.getBlock(cell.sub(0, 1, 0)).compare(Block.STONE)) unsupportedFloor++;
                }
                for (var foe : rooms.foes(room.id())) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    var cell = foe.position().add(dx, 0, dz);
                    world.loadChunk(cell).join();
                    assertTrue(world.getBlock(cell).air());
                    assertTrue(world.getBlock(cell.add(0, 1, 0)).air());
                }
            }
            assertTrue(plants > 0 && stones > 0 && unsupportedFloor > 0);
        } finally {
            process.stop();
        }
    }

    @Test
    public void oreChamberUsesTheWeightedWallAccentWithoutSealingGates() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var raw = DungeonLayoutPlannerTest.master();
            raw.getAsJsonObject("generation").add("roomTypes", JsonParser.parseString("""
                    [{"type":"ORE_CHAMBER"}]
                    """));
            raw.add("theme", JsonParser.parseString("""
                    {"decorations":{"accent":[{"material":"IRON_ORE","weight":3},
                                               {"material":"GOLD_ORE","weight":1}]}}
                    """));
            var rooms = new DungeonRooms(raw, 194, DungeonMobProfile::standard);
            var world = process.instance().createInstanceContainer();
            world.setGenerator(rooms::generate);
            var corridor = new HashSet<DungeonLayout.Point>();
            for (var edge : rooms.layout.connections()) for (var cell : edge.centerLine())
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    corridor.add(new DungeonLayout.Point(cell.x() + dx, cell.z() + dz));

            int iron = 0, gold = 0, clearDoorways = 0;
            int y = rooms.layout.baseY();
            for (var room : rooms.layout.rooms()) {
                if (room.type() != DungeonRoomType.ORE_CHAMBER) continue;
                var random = new SplittableRandom(194 ^ (0x510E527FADE682D1L * (room.id() + 1L)));
                var b = room.bounds();
                for (int x = b.minX(); x <= b.maxX(); x++) for (int z = b.minZ(); z <= b.maxZ(); z++) {
                    if (!room.contains(x, z) || room.interior(x, z)) continue;
                    var pos = new Pos(x, y + 1, z);
                    world.loadChunk(pos).join();
                    boolean doorway = corridor.contains(new DungeonLayout.Point(x, z));
                    for (int h = 1; h < rooms.layout.roomHeight() - 1; h++) {
                        var expected = random.nextDouble() < .14
                                ? random.nextInt(4) < 3 ? Block.IRON_ORE : Block.GOLD_ORE : Block.STONE_BRICKS;
                        if (doorway) {
                            if (h <= 4) {
                                assertTrue(world.getBlock(pos.withY(y + h)).air());
                                clearDoorways++;
                            }
                        } else {
                            assertEquals(expected, world.getBlock(pos.withY(y + h)));
                            if (expected == Block.IRON_ORE) iron++;
                            if (expected == Block.GOLD_ORE) gold++;
                        }
                    }
                }
            }
            assertTrue(iron > 0 && gold > 0 && clearDoorways > 0);
        } finally {
            process.stop();
        }
    }

    @Test
    public void caveInRubbleUsesThemeInBothLandscapesAndLeavesAnOpenRoute() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            for (String landscape : java.util.List.of("INDOOR", "PLAINS")) {
                var raw = DungeonLayoutPlannerTest.master();
                raw.getAsJsonObject("generation").add("roomTypes", JsonParser.parseString("""
                        [{"type":"COLLAPSED"}]
                        """));
                raw.add("theme", JsonParser.parseString("""
                        {"landscape":"%s",
                         "floor":[{"material":"STONE"}],
                         "decorations":{"rubble":[{"material":"TUFF","weight":2},
                                                    {"material":"COBBLED_DEEPSLATE","weight":1}]}}
                        """.formatted(landscape)));
                var rooms = new DungeonRooms(raw, 194, DungeonMobProfile::standard);
                var world = process.instance().createInstanceContainer();
                world.setGenerator(rooms::generate);
                var lane = new HashSet<DungeonLayout.Point>();
                for (var edge : rooms.layout.connections()) for (var point : edge.centerLine())
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                        lane.add(new DungeonLayout.Point(point.x() + dx, point.z() + dz));
                int counted = 0, y = rooms.layout.baseY() + 1;
                for (var room : rooms.layout.rooms()) {
                    var b = room.bounds();
                    for (int x = b.minX(); x <= b.maxX(); x++) for (int z = b.minZ(); z <= b.maxZ(); z++) {
                        if (!room.interior(x, z)) continue;
                        var cell = new Pos(x, y, z);
                        world.loadChunk(cell).join();
                        Block block = world.getBlock(cell);
                        if (!(block.compare(Block.TUFF) || block.compare(Block.COBBLED_DEEPSLATE))) continue;
                        counted++;
                        assertEquals(DungeonRoomType.COLLAPSED, room.type());
                        assertNotEquals(DungeonLayout.RoomRole.BOSS, room.role());
                        assertTrue(Math.abs(x - b.centerX()) > 2 && Math.abs(z - b.centerZ()) > 2);
                        assertFalse(lane.contains(new DungeonLayout.Point(x, z)));
                        assertTrue(world.getBlock(cell.add(0, 1, 0)).air());
                    }
                    for (var foe : rooms.foes(room.id()))
                        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                            var at = foe.position().add(dx, 0, dz);
                            world.loadChunk(at).join();
                            var atSpawn = world.getBlock(at);
                            if (dx == 0 && dz == 0) assertTrue(atSpawn.air());
                            assertFalse(atSpawn.compare(Block.TUFF) || atSpawn.compare(Block.COBBLED_DEEPSLATE));
                        }
                }
                assertTrue("瓦礫を生成する: " + landscape, counted > 0);
                process.instance().unregisterInstance(world);
            }
        } finally {
            process.stop();
        }
    }

    private static void verify(boolean plains) {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var raw = DungeonLayoutPlannerTest.master();
            raw.getAsJsonObject("generation").add("roomTypes",
                    JsonParser.parseString("[{\"type\":\"SUPPORT_HALL\"}]"));
            var theme = JsonParser.parseString("""
                    {"decorations":{"supportMaterial":"MANGROVE_LOG","beamMaterial":"STRIPPED_DARK_OAK_LOG"}}
                    """).getAsJsonObject();
            if (plains) theme.addProperty("landscape", "PLAINS");
            raw.add("theme", theme);
            var rooms = new DungeonRooms(raw, 194, DungeonMobProfile::standard);
            var instance = process.instance().createInstanceContainer();
            instance.setGenerator(rooms::generate);
            int floor = rooms.layout.baseY();
            int roof = floor + rooms.layout.roomHeight() - 1;
            var path = new HashSet<DungeonLayout.Point>();
            for (var edge : rooms.layout.connections()) for (var cell : edge.centerLine()) {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    path.add(new DungeonLayout.Point(cell.x() + dx, cell.z() + dz));
            }
            int pillars = 0, doorways = 0, beams = 0;
            for (var room : rooms.layout.rooms()) {
                if (room.type() != DungeonRoomType.SUPPORT_HALL) continue;
                var b = room.bounds();
                for (int x = b.minX(); x <= b.maxX(); x++) for (int z = b.minZ(); z <= b.maxZ(); z++) {
                    if (!room.contains(x, z)) continue;
                    var cell = new Pos(x, floor + 1, z);
                    if (!room.interior(x, z) && Math.floorMod(x * 31 + z * 17 + room.id(), 5) == 0) {
                        instance.loadChunk(cell).join();
                        if (path.contains(new DungeonLayout.Point(x, z))) {
                            assertTrue(instance.getBlock(cell).air());
                            assertTrue(instance.getBlock(cell.add(0, 1, 0)).air());
                            doorways++;
                        } else {
                            assertEquals(plains ? Block.STONE_BRICKS : Block.MANGROVE_LOG, instance.getBlock(cell));
                            assertTrue(instance.getBlock(cell.sub(0, 1, 0)).solid());
                            pillars++;
                        }
                    } else if (room.interior(x, z) && (x == b.centerX() || z == b.centerZ())) {
                        instance.loadChunk(cell).join();
                        assertTrue(instance.getBlock(cell).air());
                        assertEquals(plains ? Block.BARRIER : Block.STRIPPED_DARK_OAK_LOG,
                                instance.getBlock(cell.withY(roof)));
                        beams++;
                    }
                }
            }
            assertTrue(pillars > 0 && doorways > 0 && beams > 0);
        } finally {
            process.stop();
        }
    }
}
